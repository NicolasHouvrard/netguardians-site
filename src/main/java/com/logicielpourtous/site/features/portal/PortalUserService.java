package com.logicielpourtous.site.features.portal;

import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.customers.Contact;
import com.logicielpourtous.site.features.identite.SocieteIdentite;
import com.logicielpourtous.site.features.identite.SocieteIdentiteRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.role.RoleRepository;
import com.logicielpourtous.site.features.user.Appartenance;
import com.logicielpourtous.site.features.user.AppartenanceRepository;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import com.logicielpourtous.site.features.commun.ServerRoleProperties;
import com.logicielpourtous.site.features.role.AdminServeur;
import java.util.UUID;

@Service
public class PortalUserService {

    private final UserRepository    userRepository;
    private final RoleRepository    roleRepository;
    private final TenantRepository  tenantRepository;
    private final PasswordEncoder   passwordEncoder;
    private final AppartenanceRepository appartenanceRepository;
    private final ServerRoleProperties serverRoleProperties;
    private final SocieteIdentiteRepository societes;

    public PortalUserService(UserRepository userRepository,
                             RoleRepository roleRepository,
                             TenantRepository tenantRepository,
                             PasswordEncoder passwordEncoder,
                             AppartenanceRepository appartenanceRepository,
                             ServerRoleProperties serverRoleProperties,
                             SocieteIdentiteRepository societes) {
        this.userRepository   = userRepository;
        this.roleRepository   = roleRepository;
        this.tenantRepository = tenantRepository;
        this.passwordEncoder  = passwordEncoder;
        this.appartenanceRepository = appartenanceRepository;
        this.serverRoleProperties = serverRoleProperties;
        this.societes = societes;
    }

    public record CreationResult(User user, String tempPassword) {}

    /**
     * Crée un compte portail pour un contact s'il n'en possède pas déjà un.
     * Retourne un Optional vide si l'email est absent ou déjà enregistré.
     */
    public Optional<CreationResult> createForContact(Contact contact, Long customerId, String... roleNames) {
        if (contact.getEmail() == null || contact.getEmail().isBlank()) return Optional.empty();
        if (userRepository.findByEmail(contact.getEmail()).isPresent())  return Optional.empty();

        String tempPwd = UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        User user = buildUser(contact.getEmail(), contact.getFullName(), customerId, tempPwd, roleNames);
        userRepository.save(user);
        return Optional.of(new CreationResult(user, tempPwd));
    }

    /** Rôles de société qu'un compte de portail peut recevoir par {@link #createExplicit} (noms préfixés). */
    public static final Set<String> ROLES_PORTAIL = Set.of("ROLE_CLIENT", "ROLE_GESTIONNAIRE");

    /** Type des rôles de société (voir {@code DataInitializer}). */
    private static final String TYPE_ROLE_CLIENT = "CLIENT";

    /** Nom de rôle préfixé {@code ROLE_} (les écrans historiques passent encore {@code CLIENT}/{@code GESTIONNAIRE}). */
    public static String nomDeRole(String nom) {
        if (nom == null) return null;
        String net = nom.trim().toUpperCase(Locale.ROOT);
        return net.startsWith("ROLE_") ? net : "ROLE_" + net;
    }

    /** Vrai si le rôle est celui de gestionnaire, préfixé ou hérité sans préfixe. */
    public static boolean estGestionnaire(Role role) {
        return role != null && "ROLE_GESTIONNAIRE".equals(nomDeRole(role.getName()));
    }

    /**
     * Crée un compte portail à partir d'un email / nom explicites (inscription prospect).
     *
     * @throws IllegalArgumentException si le rôle n'est pas l'un des {@link #ROLES_PORTAIL}
     */
    public CreationResult createExplicit(String email, String fullName, String rawPassword,
                                         Long customerId, String roleName) {
        if (!ROLES_PORTAIL.contains(nomDeRole(roleName))) {
            throw new IllegalArgumentException("Rôle non disponible pour un compte de portail.");
        }
        User user = buildUser(email, fullName, customerId, rawPassword, roleName);
        userRepository.save(user);
        return new CreationResult(user, rawPassword);
    }

    /**
     * Noms (préfixés) des rôles d'un compte de portail. Les anciens comptes portent encore des rôles sans préfixe :
     * ils sont lus à travers {@link #nomDeRole}.
     */
    private static final Set<String> NOMS_ROLES_PORTAIL = ROLES_PORTAIL;

    /** Vrai si le compte ne porte que des rôles de portail (CLIENT, GESTIONNAIRE). */
    public static boolean compteDePortail(User user) {
        return rolesDePortail(user.getRoles());
    }

    /**
     * Vrai si l'utilisateur connecté peut rattacher, modifier, réinitialiser, changer de rôle ou supprimer ce compte
     * depuis l'écran de la fiche client {@code ficheDeLEcran} (fiche client de l'intranet, équipe de l'espace client).
     * Un administrateur le peut toujours, sauf pour un compte portant un rôle réservé (ADMIN Serveur, sur le Maître)
     * que l'appelant ne peut pas gérer. Sinon, il faut :
     * <ul>
     *   <li>que le compte ne porte que des rôles de portail, sur sa fiche comme sur chacune de ses appartenances ;</li>
     *   <li>qu'il ne soit rattaché à aucune autre fiche que celle de l'écran ({@code customerId} nul ou égal) ;</li>
     *   <li>que chacune de ses appartenances soit la sienne (même tenant, fiche nulle ou égale à la sienne, sans
     *       société du registre) : toute autre appartenance le rend membre d'une autre société.</li>
     * </ul>
     */
    public boolean gerableDepuisLesEcransClients(User user, Long ficheDeLEcran) {
        if (porteUnRoleProtege(user)) return false;
        if (utilisateurConnecteAdministrateur()) return true;
        if (!compteDePortail(user)) return false;
        if (user.getCustomerId() != null && !user.getCustomerId().equals(ficheDeLEcran)) return false;
        for (Appartenance a : appartenanceRepository.findByUserIdOrderById(user.getId())) {
            if (!rolesDePortail(a.getRoles()) || !appartenanceDeSaFiche(user, a)) return false;
        }
        return true;
    }

    /** Compte portant le role ADMIN Serveur (fiche ou appartenance) alors que l'appelant ne peut pas gerer ce role. */
    private boolean porteUnRoleProtege(User user) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return AdminServeur.compteProtege(user.getRoles(),
                appartenanceRepository.findByUserIdOrderById(user.getId()).stream().map(Appartenance::getRoles).toList(),
                auth == null ? java.util.List.of() : auth.getAuthorities(), serverRoleProperties.getRole());
    }

    private static boolean rolesDePortail(Set<Role> roles) {
        return roles.stream().allMatch(r -> r.getName() != null
                && NOMS_ROLES_PORTAIL.contains(nomDeRole(r.getName())));
    }

    /**
     * Vrai si l'appartenance est celle du compte lui-même : même tenant que le compte, fiche client nulle ou égale à
     * celle du compte, et soit sans société du registre, soit avec la société de SA propre fiche (celle que
     * l'inscription ou la création d'accès rattache désormais d'office). Toute autre société le rend membre d'une
     * autre société.
     */
    private boolean appartenanceDeSaFiche(User user, Appartenance a) {
        Long tenantCompte = user.getTenant() != null ? user.getTenant().getId() : null;
        Long tenantAppartenance = a.getTenant() != null ? a.getTenant().getId() : null;
        return (a.getSocieteId() == null || societeDeSaFiche(user, a.getSocieteId()))
                && Objects.equals(tenantCompte, tenantAppartenance)
                && (a.getCustomerId() == null || a.getCustomerId().equals(user.getCustomerId()));
    }

    /** Vrai si la société du registre est celle de la fiche client du compte (pont {@code customers}/fiche). */
    private boolean societeDeSaFiche(User user, Long societeId) {
        if (user.getCustomerId() == null) return false;
        return societes.findByFicheTypeAndFicheId("customers", user.getCustomerId()).stream()
                .map(SocieteIdentite::getId).anyMatch(societeId::equals);
    }

    private static boolean utilisateurConnecteAdministrateur() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
    }

    public void promoteToGestionnaire(User user) {
        Role g = ensureRole("ROLE_GESTIONNAIRE");
        user.getRoles().removeIf(r -> r.getName() != null && "ROLE_CLIENT".equals(nomDeRole(r.getName())));
        user.getRoles().add(g);
        userRepository.save(user);
    }

    public void demoteToClient(User user) {
        Role c = ensureRole("ROLE_CLIENT");
        user.getRoles().removeIf(PortalUserService::estGestionnaire);
        user.getRoles().add(c);
        userRepository.save(user);
    }

    // ── private helpers ──────────────────────────────────────────────────

    private User buildUser(String email, String fullName, Long customerId,
                            String rawPassword, String... roleNames) {
        Tenant tenant = tenantRepository.findAll().stream().findFirst()
                .orElseThrow(() -> new IllegalStateException("Aucun tenant trouvé"));
        User user = new User();
        user.setEmail(email);
        user.setFullName(fullName != null ? fullName : email);
        user.setPassword(passwordEncoder.encode(rawPassword));
        user.setCustomerId(customerId);
        user.setTenant(tenant);
        user.setMustChangePassword(true);
        for (String roleName : roleNames) {
            user.getRoles().add(ensureRole(roleName));
        }
        return user;
    }

    /** Rôle de société (préfixé, de type CLIENT) : créé typé s'il manque, jamais sans préfixe ni sans type. */
    private Role ensureRole(String name) {
        String nom = nomDeRole(name);
        return roleRepository.findByName(nom).orElseGet(() -> {
            String sansPrefixe = nom.substring("ROLE_".length());
            String libelle = sansPrefixe.charAt(0) + sansPrefixe.substring(1).toLowerCase(Locale.ROOT);
            return roleRepository.save(new Role(nom, libelle, TYPE_ROLE_CLIENT));
        });
    }
}
