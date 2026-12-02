package com.logicielpourtous.site.features.user;

import java.security.SecureRandom;
import java.util.Base64;

import org.springframework.context.annotation.Conditional;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.commun.AdressesEmail;
import com.logicielpourtous.site.features.commun.ComptesIdentites;
import com.logicielpourtous.site.features.commun.SurMaitre;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;

/**
 * Compte local du Maitre pour une identite du compte unique : il permet a la personne de se connecter par Authelia
 * (pages du Maitre qui la concernent), sans aucun droit. Sans role ni appartenance, ouvert seulement par la connexion
 * unique ; son mot de passe local est l'empreinte d'un secret aleatoire jetable, jamais conserve ni journalise.
 * Present sur le Maitre seulement.
 * <p>
 * Tenant : celui du plus ancien administrateur actif, a defaut le premier tenant cree (meme regle que
 * {@link ComptesAdministrateursImpl}).
 */
@Service
@Conditional(SurMaitre.class)
public class ComptesIdentitesImpl implements ComptesIdentites {

    private static final SecureRandom ALEA = new SecureRandom();
    private static final int NOM_MAX = 200;

    private final UserRepository users;
    private final TenantRepository tenants;
    private final PasswordEncoder passwordEncoder;

    public ComptesIdentitesImpl(UserRepository users, TenantRepository tenants, PasswordEncoder passwordEncoder) {
        this.users = users;
        this.tenants = tenants;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    @Transactional
    public void assurerCompteLocal(String email, String nom) {
        String adresse = AdressesEmail.normaliser(email)
                .orElseThrow(() -> new IllegalArgumentException("Adresse invalide."));
        if (!users.findAllByEmailIgnoreCase(adresse).isEmpty()) {
            return;
        }
        String affiche = nom == null || nom.isBlank() ? adresse : nom.strip();
        User user = new User();
        user.setEmail(adresse);
        user.setFullName(affiche.length() > NOM_MAX ? affiche.substring(0, NOM_MAX) : affiche);
        user.setPassword(passwordEncoder.encode(secretJetable()));
        user.setMustChangePassword(false);
        user.setSsoSeulement(true);
        user.setActive(true);
        user.setTenant(tenantDuServeur());
        user.marquerEmailVerifie();
        users.saveAndFlush(user);
    }

    private Tenant tenantDuServeur() {
        return users.findActifsAvecRole(ComptesAdministrateursImpl.ROLE_ADMIN).stream()
                .map(User::getTenant)
                .filter(t -> t != null)
                .findFirst()
                .or(tenants::findFirstByOrderByIdAsc)
                .orElseThrow(() -> new IllegalStateException("Aucun tenant sur ce serveur."));
    }

    private static String secretJetable() {
        byte[] octets = new byte[32];
        ALEA.nextBytes(octets);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(octets);
    }
}
