package com.logicielpourtous.site.features.portal;

import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.customers.Contact;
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

    public PortalUserService(UserRepository userRepository,
                             RoleRepository roleRepository,
                             TenantRepository tenantRepository,
                             PasswordEncoder passwordEncoder,
                             AppartenanceRepository appartenanceRepository,
                             ServerRoleProperties serverRoleProperties) {
        this.userRepository   = userRepository;
        this.roleRepository   = roleRepository;
        this.tenantRepository = tenantRepository;
        this.passwordEncoder  = passwordEncoder;
        this.appartenanceRepository = appartenanceRepository;
        this.serverRoleProperties = serverRoleProperties;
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

    /** Rôles qu'un compte de portail peut recevoir par {@link #createExplicit}. */
    public static final Set<String> ROLES_PORTAIL = Set.of("CLIENT", "GESTIONNAIRE");

    /**
     * Crée un compte portail à partir d'un email / nom explicites (inscription prospect).
     *
     * @throws IllegalArgumentException si le rôle n'est pas l'un des {@link #ROLES_PORTAIL}
     */
    public CreationResult createExplicit(String email, String fullName, String rawPassword,
                                         Long customerId, String roleName) {
        if (!ROLES_PORTAIL.contains(roleName)) {
            throw new IllegalArgumentException("Rôle non disponible pour un compte de portail.");
        }
        User user = buildUser(email, fullName, customerId, rawPassword, roleName);
        userRepository.save(user);
        return new CreationResult(user, rawPassword);
    }

    /** Noms de rôle d'un compte de portail, avec ou sans préfixe {@code ROLE_}. */
    private static final Set<String> NOMS_ROLES_PORTAIL =
            Set.of("CLIENT", "GESTIONNAIRE", "ROLE_CLIENT", "ROLE_GESTIONNAIRE");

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
                && NOMS_ROLES_PORTAIL.contains(r.getName().toUpperCase(Locale.ROOT)));
    }

    /**
     * Vrai si l'appartenance est celle du compte lui-même : même tenant que le compte, fiche client nulle ou égale à
     * celle du compte, sans société du registre.
     */
    private static boolean appartenanceDeSaFiche(User user, Appartenance a) {
        Long tenantCompte = user.getTenant() != null ? user.getTenant().getId() : null;
        Long tenantAppartenance = a.getTenant() != null ? a.getTenant().getId() : null;
        return a.getSocieteId() == null
                && Objects.equals(tenantCompte, tenantAppartenance)
                && (a.getCustomerId() == null || a.getCustomerId().equals(user.getCustomerId()));
    }

    private static boolean utilisateurConnecteAdministrateur() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
    }

    public void promoteToGestionnaire(User user) {
        Role g = ensureRole("GESTIONNAIRE");
        Role c = roleRepository.findByName("CLIENT").orElse(null);
        if (c != null) user.getRoles().remove(c);
        user.getRoles().add(g);
        userRepository.save(user);
    }

    public void demoteToClient(User user) {
        Role c = ensureRole("CLIENT");
        Role g = roleRepository.findByName("GESTIONNAIRE").orElse(null);
        if (g != null) user.getRoles().remove(g);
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

    private Role ensureRole(String name) {
        return roleRepository.findByName(name)
                .orElseGet(() -> roleRepository.save(new Role(name)));
    }
}
