package com.logicielpourtous.site.features.user;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.ModeAffichageCompte;

/** Preference de mode d'affichage portee par la colonne {@code users.mode_affichage}. */
@Component
class ModeAffichageCompteImpl implements ModeAffichageCompte {

    private final UserRepository users;

    ModeAffichageCompteImpl(UserRepository users) {
        this.users = users;
    }

    @Override
    @Transactional(readOnly = true)
    public String preferenceDuCompteCourant() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        if (a == null || !(a.getPrincipal() instanceof CustomUserDetails d) || d.getUserId() == null) {
            return null;
        }
        return users.findModeAffichageById(d.getUserId());
    }

    @Override
    @Transactional
    public void enregistrer(Long utilisateurId, String valeur) {
        if (utilisateurId == null || valeur == null || !VALEURS.contains(valeur)) {
            throw new IllegalArgumentException("Mode d'affichage invalide");
        }
        users.mettreAJourModeAffichage(utilisateurId, valeur);
    }
}
