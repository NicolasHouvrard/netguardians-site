package com.logicielpourtous.site.features.user;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.commun.ComptesAdministrateurs;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.role.RoleRepository;

/**
 * Comptes administrateurs poses par la synchronisation des administrateurs federes, avec la structure du compte
 * administrateur local : le role {@code ROLE_ADMIN} sur la fiche {@link User} (source des autorites tant que la
 * personne n'a qu'une societe, voir {@code CustomUserDetails}), le tenant de ce serveur, et une {@link Appartenance}
 * a ce tenant portant le meme role (forme donnee a tout compte existant par {@code V5__appartenances.sql}).
 * <p>
 * Tenant de ce serveur : celui du plus ancien administrateur actif (le compte administrateur local), a defaut le
 * premier tenant cree.
 */
@Service
public class ComptesAdministrateursImpl implements ComptesAdministrateurs {

    static final String ROLE_ADMIN = "ROLE_ADMIN";

    private static final SecureRandom ALEA = new SecureRandom();

    private final UserRepository users;
    private final AppartenanceRepository appartenances;
    private final RoleRepository roles;
    private final TenantRepository tenants;
    private final PasswordEncoder passwordEncoder;

    public ComptesAdministrateursImpl(UserRepository users, AppartenanceRepository appartenances, RoleRepository roles,
                                      TenantRepository tenants, PasswordEncoder passwordEncoder) {
        this.users = users;
        this.appartenances = appartenances;
        this.roles = roles;
        this.tenants = tenants;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<StatutCompte> trouver(String email) {
        return compte(email).map(this::statut);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<StatutCompte> trouverParId(Long userId) {
        return userId == null ? Optional.empty() : users.findById(userId).map(this::statut);
    }

    private StatutCompte statut(User u) {
        return new StatutCompte(u.getId(), u.getEmail(), u.isActive(), estAdministrateur(u), u.getEmailVerifiedAt() != null,
                u.isSsoSeulement());
    }

    @Override
    @Transactional
    public long creerAdministrateurSansMotDePasse(String email) {
        String adresse = normaliser(email);
        if (!users.findAllByEmailIgnoreCase(adresse).isEmpty()) {
            throw new IllegalStateException("Un compte existe deja pour cette adresse.");
        }
        Role admin = roleAdmin();
        Tenant tenant = tenantDuServeur();

        User user = new User();
        user.setEmail(adresse);
        user.setFullName(adresse);
        // Secret aleatoire jetable : seule son empreinte est enregistree, il n'est ni conserve ni journalise.
        user.setPassword(passwordEncoder.encode(secretJetable()));
        user.setMustChangePassword(false);
        user.setSsoSeulement(true);
        user.setActive(true);
        user.setTenant(tenant);
        user.getRoles().add(admin);
        user.marquerEmailVerifie();
        User enregistre = users.saveAndFlush(user);

        Appartenance appartenance = new Appartenance();
        appartenance.setUserId(enregistre.getId());
        appartenance.setTenant(tenant);
        appartenance.getRoles().add(admin);
        appartenances.save(appartenance);
        return enregistre.getId();
    }

    @Override
    @Transactional
    public long accorderAdministrateur(String email) {
        User user = compteExistant(email);
        if (estAdministrateur(user)) {
            return user.getId();
        }
        if (user.getEmailVerifiedAt() == null) {
            throw new IllegalStateException("Adresse du compte non verifiee : promotion refusee.");
        }
        Role admin = roleAdmin();
        user.getRoles().add(admin);
        // Seule la connexion unique ouvre desormais ce compte : l'ancien mot de passe local est remplace par
        // l'empreinte d'un secret jetable (ce qui invalide aussi les cookies « se souvenir de moi », signes avec
        // l'empreinte), et toute reinitialisation de mot de passe en cours est annulee. Le retrait du role ne
        // restaure pas l'ancien mot de passe.
        user.setPassword(passwordEncoder.encode(secretJetable()));
        user.setMustChangePassword(false);
        user.setSsoSeulement(true);
        user.setResetToken(null);
        user.setResetTokenExpiresAt(null);
        users.save(user);
        for (Appartenance a : appartenancesAuTenantDuCompte(user)) {
            a.getRoles().add(admin);
            appartenances.save(a);
        }
        return user.getId();
    }

    @Override
    @Transactional
    public void retirerAdministrateur(Long userId) {
        User user = compteParId(userId);
        user.getRoles().removeIf(r -> ROLE_ADMIN.equals(r.getName()));
        users.save(user);
        for (Appartenance a : appartenancesAuTenantDuCompte(user)) {
            if (a.getRoles().removeIf(r -> ROLE_ADMIN.equals(r.getName()))) {
                appartenances.save(a);
            }
        }
    }

    @Override
    @Transactional
    public void desactiver(Long userId) {
        User user = compteParId(userId);
        user.setActive(false);
        users.save(user);
    }

    @Override
    @Transactional
    public void reactiverAdministrateur(Long userId) {
        User user = compteParId(userId);
        if (!user.isSsoSeulement()) {
            // Un compte cree par la synchronisation l'est toujours ; tout autre etat est inattendu : rien n'est change.
            throw new IllegalStateException("Compte non ouvert seulement par la connexion unique : non reactive.");
        }
        Role admin = roleAdmin();
        user.setActive(true);
        if (user.getRoles().stream().noneMatch(r -> ROLE_ADMIN.equals(r.getName()))) {
            user.getRoles().add(admin);
        }
        user.setResetToken(null);
        user.setResetTokenExpiresAt(null);
        users.save(user);
        for (Appartenance a : appartenancesAuTenantDuCompte(user)) {
            if (a.getRoles().stream().noneMatch(r -> ROLE_ADMIN.equals(r.getName()))) {
                a.getRoles().add(admin);
                appartenances.save(a);
            }
        }
    }

    @Override
    @Transactional(readOnly = true)
    public long compterAdministrateursActifs() {
        return users.countActifsAdministrateurs(ROLE_ADMIN);
    }

    private Optional<User> compte(String email) {
        List<User> trouves = users.findAllByEmailIgnoreCase(normaliser(email));
        if (trouves.size() > 1) {
            throw new IllegalStateException("Plusieurs comptes pour cette adresse.");
        }
        return trouves.stream().findFirst();
    }

    private User compteParId(Long userId) {
        return (userId == null ? Optional.<User>empty() : users.findById(userId))
                .orElseThrow(() -> new IllegalStateException("Aucun compte pour cet identifiant."));
    }

    private User compteExistant(String email) {
        return compte(email).orElseThrow(() -> new IllegalStateException("Aucun compte pour cette adresse."));
    }

    /** Administrateur sur la fiche ou dans l'une de ses appartenances : un tel compte n'est jamais promu. */
    private boolean estAdministrateur(User user) {
        if (user.getRoles().stream().anyMatch(r -> ROLE_ADMIN.equals(r.getName()))) {
            return true;
        }
        return appartenances.findByUserIdOrderById(user.getId()).stream()
                .flatMap(a -> a.getRoles().stream())
                .anyMatch(r -> ROLE_ADMIN.equals(r.getName()));
    }

    /** Appartenances au tenant de la fiche du compte : celles qui portent ses roles dans la societe du serveur. */
    private List<Appartenance> appartenancesAuTenantDuCompte(User user) {
        if (user.getTenant() == null) {
            return List.of();
        }
        Long tenantId = user.getTenant().getId();
        return appartenances.findByUserIdOrderById(user.getId()).stream()
                .filter(a -> a.getTenant() != null && tenantId.equals(a.getTenant().getId()))
                .toList();
    }

    private Role roleAdmin() {
        return roles.findByName(ROLE_ADMIN)
                .orElseThrow(() -> new IllegalStateException("Role administrateur absent."));
    }

    private Tenant tenantDuServeur() {
        return users.findActifsAvecRole(ROLE_ADMIN).stream()
                .map(User::getTenant)
                .filter(t -> t != null)
                .findFirst()
                .or(tenants::findFirstByOrderByIdAsc)
                .orElseThrow(() -> new IllegalStateException("Aucun tenant sur ce serveur."));
    }

    private static String normaliser(String email) {
        return email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
    }

    private static String secretJetable() {
        byte[] octets = new byte[32];
        ALEA.nextBytes(octets);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(octets);
    }
}
