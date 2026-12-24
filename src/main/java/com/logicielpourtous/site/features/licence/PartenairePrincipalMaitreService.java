package com.logicielpourtous.site.features.licence;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.clients.CapaciteSociete;
import com.logicielpourtous.site.features.clients.CapaciteSocieteRepository;
import com.logicielpourtous.site.features.clients.TypeCapacite;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.identite.NumerosSociete;
import com.logicielpourtous.site.features.identite.SocieteIdentite;
import com.logicielpourtous.site.features.identite.SocieteIdentiteRepository;

/**
 * Designation, par le Maitre, du partenaire principal de chaque serveur (par SIREN). Le SIREN est
 * normalise puis valide (9 chiffres + cle de Luhn) avant toute ecriture ; vide ou {@code null}
 * efface la designation. Le serveur concerne tire cette valeur avec sa cle de licence.
 */
@Service
public class PartenairePrincipalMaitreService {

    private static final Logger log = LoggerFactory.getLogger(PartenairePrincipalMaitreService.class);

    /** Partenaire propose dans la liste de choix : SIREN et libelle (nom du tenant proprietaire, sinon le SIREN). */
    public record PartenaireConnu(String siren, String libelle) {
    }

    private final LicenceServeurRepository licenceServeurRepository;
    private final CapaciteSocieteRepository capaciteSocieteRepository;
    private final SocieteIdentiteRepository societeIdentiteRepository;
    private final TenantRepository tenantRepository;

    public PartenairePrincipalMaitreService(LicenceServeurRepository licenceServeurRepository,
                                            CapaciteSocieteRepository capaciteSocieteRepository,
                                            SocieteIdentiteRepository societeIdentiteRepository,
                                            TenantRepository tenantRepository) {
        this.licenceServeurRepository = licenceServeurRepository;
        this.capaciteSocieteRepository = capaciteSocieteRepository;
        this.societeIdentiteRepository = societeIdentiteRepository;
        this.tenantRepository = tenantRepository;
    }

    @jakarta.persistence.PersistenceContext
    private jakarta.persistence.EntityManager entityManager;

    private static final int LONGUEUR_MAX = 255;
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    /**
     * Enregistre le futur partenaire principal : SIREN (normalise, Luhn), raison sociale et e-mail. Avec un
     * SIREN, les deux autres champs sont obligatoires ; tout vide efface la designation.
     */
    @Transactional
    public void definir(Long serveurId, String sirenBrut, String raisonSociale, String email, String auteur) {
        // Verrou global d'abord (ordre unique : jamais de verrou de ligne avant lui), puis ligne du serveur verrouillee :
        // une revocation concurrente est vue, et n'est jamais annulee par cette ecriture.
        entityManager.createNativeQuery("select 1 from pg_advisory_xact_lock(hashtext('principal-siren'))")
                .getSingleResult();
        LicenceServeur serveur = licenceServeurRepository.findWithLockById(serveurId)
                .orElseThrow(() -> new IllegalArgumentException("Serveur introuvable."));
        if (serveur.getStatut() != LicenceServeur.LicenceServeurStatut.ACTIF) {
            throw new IllegalStateException("Ce serveur est révoqué : le partenaire principal n'est pas modifiable.");
        }
        String siren = NumerosSociete.chiffres(sirenBrut);
        String raison = nettoyer(raisonSociale);
        String mail = nettoyer(email);
        if (siren != null && !NumerosSociete.sirenValide(siren)) {
            throw new IllegalArgumentException("SIREN invalide.");
        }
        if (siren == null && (raison != null || mail != null)) {
            throw new IllegalArgumentException(
                    "Un SIREN est obligatoire avec la raison sociale et l'e-mail du partenaire principal.");
        }
        if (siren != null) {
            if (raison == null || mail == null) {
                throw new IllegalArgumentException(
                        "La raison sociale et l'e-mail du partenaire principal sont obligatoires avec un SIREN.");
            }
            if (raison.length() > LONGUEUR_MAX) {
                throw new IllegalArgumentException(
                        "Raison sociale du partenaire principal trop longue (255 caractères maximum).");
            }
            if (mail.length() > LONGUEUR_MAX || !EMAIL.matcher(mail).matches()) {
                throw new IllegalArgumentException("E-mail du partenaire principal invalide.");
            }
        }
        if (siren != null) {
            // Un SIREN, un seul serveur actif : controle sous le verrou global pris ci-dessus, pour que deux
            // designations simultanees du meme SIREN ne passent pas toutes les deux.
            if (licenceServeurRepository.existsByPartenairePrincipalSirenAndIdNotAndStatut(
                    siren, serveurId, LicenceServeur.LicenceServeurStatut.ACTIF)) {
                throw new IllegalStateException("Ce SIREN est déjà partenaire principal d'un autre serveur.");
            }
        }
        String ancien = serveur.getPartenairePrincipalSiren();
        licenceServeurRepository.ecrirePartenairePrincipal(serveurId, siren, raison, mail);
        log.info("Partenaire principal : auteur={} serveur={} ancien={} nouveau={}", auteur, serveurId, ancien, siren);
    }

    private static String nettoyer(String valeur) {
        if (valeur == null) {
            return null;
        }
        String v = valeur.trim();
        return v.isEmpty() ? null : v;
    }

    @Transactional(readOnly = true)
    public List<PartenaireConnu> partenairesConnus() {
        List<Long> ids = capaciteSocieteRepository.findByCapacite(TypeCapacite.PARTENAIRE).stream()
                .map(CapaciteSociete::getSocieteId).distinct().toList();
        if (ids.isEmpty()) {
            return List.of();
        }
        Map<Long, String> nomsTenants = new HashMap<>();
        tenantRepository.findAll().forEach(t -> nomsTenants.put(t.getId(), t.getName()));
        return societeIdentiteRepository.findAllById(ids).stream()
                .filter(s -> s.getSiren() != null && !s.getSiren().isBlank())
                .map(s -> new PartenaireConnu(s.getSiren(), libelle(s, nomsTenants)))
                .sorted(java.util.Comparator.comparing(PartenaireConnu::libelle, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    private static String libelle(SocieteIdentite s, Map<Long, String> nomsTenants) {
        String nom = s.getProprietaireTenantId() == null ? null : nomsTenants.get(s.getProprietaireTenantId());
        return Objects.requireNonNullElse(nom == null || nom.isBlank() ? null : nom, s.getSiren());
    }
}
