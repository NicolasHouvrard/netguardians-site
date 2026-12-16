package com.logicielpourtous.site.features.clients;

import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.identite.SocieteIdentite;
import com.logicielpourtous.site.features.identite.SocieteIdentiteRepository;
import com.logicielpourtous.site.features.user.AppartenanceRepository;

/**
 * Un compte rattache aussi a une autre societe que celle de la fiche ne se gere pas depuis cette fiche, sauf par
 * l'ADMIN du partenaire principal.
 */
@Component
public class ComptesAutreSociete {

    private final FicheAcces ficheAcces;
    private final SocieteIdentiteRepository registre;
    private final AppartenanceRepository appartenances;

    ComptesAutreSociete(FicheAcces ficheAcces, SocieteIdentiteRepository registre,
            AppartenanceRepository appartenances) {
        this.ficheAcces = ficheAcces;
        this.registre = registre;
        this.appartenances = appartenances;
    }

    /** Vrai si le compte a une appartenance a une societe qui n'est pas celle de la fiche (hors ADMIN principal). */
    @Transactional(readOnly = true)
    public boolean rattacheAilleurs(Long userId, Long customerId) {
        if (ficheAcces.estAdminPrincipal()) {
            return false;
        }
        Set<Long> societesDeLaFiche = registre.findByFicheTypeAndFicheId(FicheAcces.FICHE_TYPE, customerId).stream()
                .map(SocieteIdentite::getId).collect(Collectors.toSet());
        return appartenances.findByUserIdOrderById(userId).stream()
                .anyMatch(a -> a.getSocieteId() != null && !societesDeLaFiche.contains(a.getSocieteId()));
    }
}
