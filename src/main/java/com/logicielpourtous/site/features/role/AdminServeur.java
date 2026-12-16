package com.logicielpourtous.site.features.role;

import java.util.Collection;

import org.springframework.security.core.GrantedAuthority;

import com.logicielpourtous.site.features.commun.ServerRole;

/**
 * Role ADMIN Serveur : il ouvre l'ecran de federation du Maitre. Il ne s'accorde, ne se retire et ne se supprime
 * que par un detenteur du role, et seulement sur le Maitre ; un simple ROLE_ADMIN ne suffit jamais.
 */
public final class AdminServeur {

    public static final String ROLE = "ROLE_ADMIN_SERVEUR";

    private AdminServeur() {
    }

    /**
     * Le nom designe-t-il ce role ? Compare les noms normalises (prefixe ROLE_ et casse).
     */
    public static boolean designe(String nom) {
        if (nom == null) {
            return false;
        }
        String normalise = nom.strip().toUpperCase();
        if (!normalise.startsWith("ROLE_")) {
            normalise = "ROLE_" + normalise;
        }
        return ROLE.equals(normalise);
    }

    /** L'un de ces roles est-il le role ADMIN Serveur ? */
    public static boolean porte(Collection<Role> roles) {
        return roles != null && roles.stream().anyMatch(r -> designe(r.getName()));
    }

    /** L'appelant detient-il le role, d'apres ses droits courants ? */
    public static boolean detient(Collection<? extends GrantedAuthority> droits) {
        return droits != null && droits.stream().anyMatch(a -> ROLE.equals(a.getAuthority()));
    }

    /** L'appelant peut-il accorder, retirer ou supprimer ce role : detenteur, et serveur Maitre seulement. */
    public static boolean peutGerer(Collection<? extends GrantedAuthority> droits, ServerRole roleServeur) {
        return roleServeur == ServerRole.MASTER && detient(droits);
    }
}
