package com.logicielpourtous.site.features.user;

import java.security.SecureRandom;
import java.util.Base64;

import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;

/** Regles communes aux comptes crees sans mot de passe par ce module. */
final class ComptesLocaux {

    private static final SecureRandom ALEA = new SecureRandom();

    private ComptesLocaux() {
    }

    /** Tenant de ce serveur : celui du plus ancien administrateur actif, a defaut le premier tenant cree. */
    static Tenant tenantDuServeur(UserRepository users, TenantRepository tenants) {
        return users.findActifsAvecRole(ComptesAdministrateursImpl.ROLE_ADMIN).stream()
                .map(User::getTenant)
                .filter(t -> t != null)
                .findFirst()
                .or(tenants::findFirstByOrderByIdAsc)
                .orElseThrow(() -> new IllegalStateException("Aucun tenant sur ce serveur."));
    }

    /** Secret aleatoire jetable (256 bits) : seule son empreinte est enregistree, jamais conserve ni journalise. */
    static String secretJetable() {
        byte[] octets = new byte[32];
        ALEA.nextBytes(octets);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(octets);
    }
}
