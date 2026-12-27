package com.logicielpourtous.site.features.user;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.PageAccueilCompte;

/** Page d'accueil choisie, portee par la colonne {@code users.page_accueil}. */
@Component
class PageAccueilCompteImpl implements PageAccueilCompte {

    private final UserRepository users;

    PageAccueilCompteImpl(UserRepository users) {
        this.users = users;
    }

    @Override
    @Transactional(readOnly = true)
    public String pageDuCompteCourant() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        if (a == null || !(a.getPrincipal() instanceof CustomUserDetails d) || d.getUserId() == null) {
            return null;
        }
        return users.findPageAccueilById(d.getUserId());
    }

    @Override
    @Transactional
    public void enregistrer(Long utilisateurId, String url) {
        if (utilisateurId == null) {
            throw new IllegalArgumentException("Compte manquant");
        }
        if (url != null && url.length() > LONGUEUR_MAX) {
            throw new IllegalArgumentException("Adresse de page d'accueil trop longue");
        }
        users.mettreAJourPageAccueil(utilisateurId, url);
    }
}
