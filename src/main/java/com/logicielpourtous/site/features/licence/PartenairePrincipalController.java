package com.logicielpourtous.site.features.licence;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /api/licence/partenaire-principal} : le SIREN, la raison sociale et l'e-mail du partenaire
 * principal designe par le Maitre pour le serveur appelant. L'appelant est resolu depuis le principal ({@code Long}) pose par
 * {@link LicenceApiKeyAuthFilter}, jamais depuis la requete : un serveur ne voit que ses propres valeurs.
 * Corps {@code {"siren", "raisonSociale", "email"}}, chaque valeur pouvant etre {@code null}. Chaque lecture
 * enregistre la date de lecture du serveur appelant.
 */
@RestController
@RequestMapping("/api/licence")
public class PartenairePrincipalController {

    private static final Logger log = LoggerFactory.getLogger(PartenairePrincipalController.class);

    private final LicenceServeurRepository licenceServeurRepository;

    public PartenairePrincipalController(LicenceServeurRepository licenceServeurRepository) {
        this.licenceServeurRepository = licenceServeurRepository;
    }

    @GetMapping("/partenaire-principal")
    @Transactional
    public ResponseEntity<Map<String, Object>> partenairePrincipal() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        Object principal = authentication == null ? null : authentication.getPrincipal();
        if (!(principal instanceof Long serveurId)) {
            log.warn("Appel licence refuse : principal inattendu");
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        LicenceServeur serveur = licenceServeurRepository.findById(serveurId).orElse(null);
        if (serveur == null || serveur.getStatut() != LicenceServeur.LicenceServeurStatut.ACTIF) {
            log.warn("Appel licence refuse : appelant {} n'est pas un serveur actif", serveurId);
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        // Ecriture de la seule colonne de date, puis lecture des valeurs en base : elles sont celles de la base
        // apres l'ecriture (le contexte de persistance est vide par la requete), jamais celles d'une entite
        // chargee plus tot.
        licenceServeurRepository.marquerPartenairePrincipalLu(serveurId, Instant.now());
        LicenceServeur relu = licenceServeurRepository.findById(serveurId).orElse(null);
        Map<String, Object> corps = new LinkedHashMap<>();
        corps.put("siren", relu == null ? null : relu.getPartenairePrincipalSiren());
        corps.put("raisonSociale", relu == null ? null : relu.getPartenairePrincipalRaisonSociale());
        corps.put("email", relu == null ? null : relu.getPartenairePrincipalEmail());
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(corps);
    }
}
