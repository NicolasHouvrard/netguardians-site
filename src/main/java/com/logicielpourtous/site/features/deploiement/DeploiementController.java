package com.logicielpourtous.site.features.deploiement;

import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.logicielpourtous.site.features.licence.LicenceApiKeyAuthFilter;
import com.logicielpourtous.site.features.licence.LicenceServeur;
import com.logicielpourtous.site.features.licence.LicenceServeurRepository;

/**
 * Distribution de l'ordre de deploiement bleu-vert en cours a un {@link LicenceServeur} enrole
 * (Task 5+ : l'Agent de deploiement de CE serveur, qui sonde periodiquement cette route).
 *
 * <p>Montee sur la chaine de securite existante {@code SecurityConfig.licenceApiFilterChain} (pas
 * une nouvelle chaine) : meme authentification par cle API ({@value
 * LicenceApiKeyAuthFilter#HEADER}) que les autres routes {@code /api/licence/**} — le principal
 * pose par {@link LicenceApiKeyAuthFilter} est l'id du {@link LicenceServeur} appelant, meme patron
 * que {@code LicenceEnrolementController}.
 *
 * <p>{@code GET /version-cible} expose la version que CE Maitre execute, pour que l'Agent converge vers elle.
 */
@RestController
@RequestMapping("/api/licence")
public class DeploiementController {

    private static final Logger log = LoggerFactory.getLogger(DeploiementController.class);

    private final OrdreDeploiementRepository ordreDeploiementRepository;
    private final LicenceServeurRepository licenceServeurRepository;

    /** Version que CE Maitre execute ({@code app.version}, vide = inconnue). Non finale : les tests la
     * modifient par reflexion. */
    private String versionMaitre;

    /** Dernier couple (ordre, version du Maitre) deja signale en INFO : un seul log par couple. */
    private String refusDejaSignale;

    public DeploiementController(OrdreDeploiementRepository ordreDeploiementRepository,
                                 LicenceServeurRepository licenceServeurRepository,
                                 @Value("${app.version:}") String versionMaitre) {
        this.versionMaitre = versionMaitre == null ? "" : versionMaitre.trim();
        this.ordreDeploiementRepository = ordreDeploiementRepository;
        this.licenceServeurRepository = licenceServeurRepository;
    }

    public record OrdreDeploiementReponse(String version) {}

    public record VersionCibleReponse(String version) {}

    /**
     * Version que CE Maitre execute ({@code app.version}), pour la convergence des Agents ; {@code null}
     * si inconnue. Ne lit ni n'ecrit aucun ordre. Le filtre d'authentification garantit deja un serveur
     * {@code ACTIF} ; seule la garde defensive sur le principal est conservee (403 sinon).
     */
    @GetMapping("/version-cible")
    public ResponseEntity<VersionCibleReponse> versionCible() {
        Object principal = SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        if (!(principal instanceof Long)) {
            log.warn("Appel version-cible refuse : principal inattendu {}", principal);
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        String maVersion = versionMaitre == null ? "" : versionMaitre;
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new VersionCibleReponse(maVersion.isEmpty() ? null : maVersion));
    }

    /**
     * Renvoie la version du dernier {@link OrdreDeploiement} pas encore consomme par le {@link
     * LicenceServeur} authentifie, ou {@code null} s'il n'y en a aucun (jamais emis, ou deja
     * servi a CE serveur) — voir {@link LicenceServeur#getDernierOrdreDeploiementConsommeId()}.
     * Marque l'ordre consomme pour ce serveur (persiste) avant de repondre, pour qu'un sondage
     * suivant du meme Agent ne le reçoive pas une seconde fois.
     *
     * <p>Les 2 controles ci-dessous (principal/serveur) sont des gardes defensives : {@code
     * SecurityConfig.licenceApiFilterChain} (hasRole) garantit deja qu'on ne peut atteindre cette
     * methode qu'authentifie par {@link LicenceApiKeyAuthFilter}, qui pose TOUJOURS un principal
     * {@code Long} resolu depuis un {@link LicenceServeur} existant — en pratique jamais declenchees,
     * meme discipline defensive que {@code LicenceEnrolementController#partenaireActifAuthentifieOuNull}
     * (403, pas une reponse "ok" ambigue).
     */
    @GetMapping("/ordre-deploiement")
    @Transactional
    public ResponseEntity<OrdreDeploiementReponse> ordreDeploiement() {
        Object principal = SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        if (!(principal instanceof Long serveurId)) {
            log.warn("Appel ordre-deploiement refuse : principal inattendu {}", principal);
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        LicenceServeur serveur = licenceServeurRepository.findById(serveurId).orElse(null);
        if (serveur == null) {
            log.warn("Appel ordre-deploiement refuse : serveur licence {} introuvable", serveurId);
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }

        Optional<OrdreDeploiement> dernier = ordreDeploiementRepository.findTopByOrderByCreeADescIdDesc();
        if (dernier.isEmpty() || dernier.get().getId().equals(serveur.getDernierOrdreDeploiementConsommeId())) {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new OrdreDeploiementReponse(null));
        }

        OrdreDeploiement ordre = dernier.get();
        String maVersion = versionMaitre == null ? "" : versionMaitre;
        if (!maVersion.isEmpty() && !maVersion.equals(ordre.getVersion())) {
            // Maitre en retard (typiquement l'ancien conteneur pendant une mise a jour) : l'ordre doit
            // etre servi par le Maitre de la bonne version, sinon la reponse serait perdue a la bascule.
            // Ni consomme ni servi : le prochain reveil/relance le trouvera intact.
            signalerRefus(ordre, maVersion);
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new OrdreDeploiementReponse(null));
        }
        serveur.setDernierOrdreDeploiementConsommeId(ordre.getId());
        licenceServeurRepository.save(serveur);
        log.info("Ordre de deploiement {} (version {}) servi au serveur licence {}",
                ordre.getId(), ordre.getVersion(), serveur.getId());

        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new OrdreDeploiementReponse(ordre.getVersion()));
    }

    private synchronized void signalerRefus(OrdreDeploiement ordre, String maVersion) {
        String cle = ordre.getId() + "@" + maVersion;
        if (cle.equals(refusDejaSignale)) {
            return;
        }
        refusDejaSignale = cle;
        log.info("Ordre de deploiement {} (version {}) non servi : ce Maitre tourne la version {}, "
                + "l'ordre sera servi par un Maitre de la version correspondante",
                ordre.getId(), ordre.getVersion(), maVersion);
    }
}
