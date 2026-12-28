package com.logicielpourtous.site.features.clients;

import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.identite.SocieteIdentite;
import com.logicielpourtous.site.features.identite.SocieteIdentiteRepository;
import com.logicielpourtous.site.sdk.IdentiteContrat;

/**
 * Fiche en lecture seule de la société ACTIVE de la session quand elle est partenaire ou globale (donc sans fiche
 * client). Aucun identifiant n'est accepté en paramètre : la société est toujours celle de l'appartenance active,
 * jamais une autre.
 */
@Service
public class FicheSocieteActive {

    /** Valeurs brutes du registre : à échapper à l'affichage (th:text). */
    public record FicheSociete(Long id, String siren, String tva, boolean particulier, List<String> capacites,
            String tenantNom) {}

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(FicheSocieteActive.class);

    private final IdentiteContrat identite;
    private final SocieteIdentiteRepository registre;
    private final CapaciteSocieteRepository capacites;

    public FicheSocieteActive(IdentiteContrat identite, SocieteIdentiteRepository registre,
            CapaciteSocieteRepository capacites) {
        this.identite = identite;
        this.registre = registre;
        this.capacites = capacites;
    }

    /** Vide si la session n'a pas de société active, si elle est inconnue, ou si elle n'est ni partenaire ni globale. */
    @Transactional(readOnly = true)
    public Optional<FicheSociete> courante() {
        try {
            return lire();
        }
        catch (RuntimeException e) {
            // Echec ferme : page « non lie » plutot qu'une erreur 500 ; seul le type de l'erreur est journalise.
            log.warn("Fiche de la societe active illisible ({}), refusee", e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private Optional<FicheSociete> lire() {
        Long societeId;
        try {
            societeId = identite.courante().societeId();
        }
        catch (RuntimeException e) {
            return Optional.empty();
        }
        if (societeId == null) {
            return Optional.empty();
        }
        List<String> liste = capacites.findBySocieteId(societeId).stream().map(c -> c.getCapacite().name()).sorted()
                .toList();
        if (!liste.contains(TypeCapacite.PARTENAIRE.name()) && !liste.contains(TypeCapacite.GLOBALE.name())) {
            return Optional.empty();
        }
        return registre.findById(societeId).map((SocieteIdentite s) -> new FicheSociete(s.getId(), s.getSiren(),
                s.getTva(), s.isParticulier(), liste, nomDuTenant()));
    }

    /** Nom du serveur (tenant) de l'appartenance active de la session, nul si indisponible. */
    private static String nomDuTenant() {
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof com.logicielpourtous.site.features.auth.CustomUserDetails c
                && c.getTenant() != null) {
            return c.getTenant().getName();
        }
        return null;
    }
}
