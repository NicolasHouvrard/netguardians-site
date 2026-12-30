package com.logicielpourtous.site.features.portal;

import com.logicielpourtous.site.features.clients.ManagersService;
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
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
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
    private final ManagersService managers;

    public PortalUserService(UserRepository userRepository,
                             RoleRepository roleRepository,
                             TenantRepository tenantRepository,
                             PasswordEncoder passwordEncoder,
                             AppartenanceRepository appartenanceRepository,
                             ServerRoleProperties serverRoleProperties,
                             SocieteIdentiteRepository societes,
                             ManagersService managers) {
        this.userRepository   = userRepository;
        this.roleRepository   = roleRepository;
        this.tenantRepository = tenantRepository;
        this.passwordEncoder  = passwordEncoder;
        this.appartenanceRepository = appartenanceRepository;
        this.serverRoleProperties = serverRoleProperties;
        this.societes = societes;
        this.managers = managers;
    }

    public record CreationResult(User user, String tempPassword) {}

    /**
     * Crée un compte portail pour un contact s'il n'en possède pas déjà un.
     * Retourne un Optional vide si l'email est absent ou déjà enregistré.
     */
    @Transactional
    public Optional<CreationResult> createForContact(Contact contact, Long customerId, String... roleNames) {
        if (contact.getEmail() == null || contact.getEmail().isBlank()) return Optional.empty();
        if (userRepository.findByEmail(contact.getEmail()).isPresent())  return Optional.empty();

        String tempPwd = UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        User user = buildUser(contact.getEmail(), contact.getFullName(), customerId, tempPwd, roleNames);
        userRepository.save(user);
        rattacherASaSociete(user, customerId, roleNames);
        return Optional.of(new CreationResult(user, tempPwd));
    }

    /** Rôles de société qu'un compte de portail peut recevoir par {@link #createExplicit} (noms préfixés). */
    public static final Set<String> ROLES_PORTAIL = Set.of("ROLE_CLIENT", "ROLE_GESTIONNAIRE");

    /** Type des rôles de société (voir {@code DataInitializer}). */
    private static final String TYPE_ROLE_CLIENT = "CLIENT";

    private static final String FICHE_CUSTOMERS = "customers";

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
    @Transactional
    public CreationResult createExplicit(String email, String fullName, String rawPassword,
                                         Long customerId, String roleName) {
        if (!ROLES_PORTAIL.contains(nomDeRole(roleName))) {
            throw new IllegalArgumentException("Rôle non disponible pour un compte de portail.");
        }
        User user = buildUser(email, fullName, customerId, rawPassword, roleName);
        userRepository.save(user);
        rattacherASaSociete(user, customerId, roleName);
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

    /**
     * Élève un compte au rang de gestionnaire de sa société : l'appartenance (droits du modèle, règle du dernier
     * gestionnaire) est mise à jour sous le verrou de la société par {@link ManagersService}, puis la fiche est alignée.
     */
    @Transactional
    public void promoteToGestionnaire(User user) {
        Long societeId = societeMembre(user);
        if (societeId != null) {
            managers.nommerManager(user.getId(), societeId);
        }
        Role g = ensureRole("ROLE_GESTIONNAIRE");
        user.getRoles().removeIf(r -> r.getName() != null && "ROLE_CLIENT".equals(nomDeRole(r.getName())));
        user.getRoles().add(g);
        userRepository.save(user);
    }

    /**
     * Rétrograde un compte en simple client : même chemin que {@link #promoteToGestionnaire}.
     *
     * @throws com.logicielpourtous.site.features.clients.DernierManagerException si c'est le dernier gestionnaire
     */
    @Transactional
    public void demoteToClient(User user) {
        Long societeId = societeMembre(user);
        if (societeId != null && estGestionnaireDeLaSociete(user, societeId)) {
            managers.retrograderManager(user.getId(), societeId);
        }
        Role c = ensureRole("ROLE_CLIENT");
        user.getRoles().removeIf(PortalUserService::estGestionnaire);
        user.getRoles().add(c);
        userRepository.save(user);
    }

    /**
     * Supprime le compte. S'il est membre de la société de sa fiche avec d'autres membres, la sortie passe par
     * {@link ManagersService#retirerUtilisateur} (refus si c'est le dernier gestionnaire). Seul membre de sa société, il
     * peut être supprimé. Les appartenances à d'autres sociétés disparaissent avec le compte, comme avant.
     *
     * @throws com.logicielpourtous.site.features.clients.DernierManagerException si la société resterait sans gestionnaire
     */
    @Transactional
    public void supprimerCompte(User user) {
        Long societeId = societeMembre(user);
        if (societeId != null && appartenanceRepository.findBySocieteIdOrderById(societeId).stream()
                .map(Appartenance::getUserId).anyMatch(id -> !id.equals(user.getId()))) {
            managers.retirerUtilisateur(user.getId(), societeId);
        }
        userRepository.delete(user);
    }

    /** Société du registre de la fiche du compte, si le compte en est membre (appartenance avec {@code societe_id}). */
    private Long societeMembre(User user) {
        if (user.getCustomerId() == null) return null;
        List<SocieteIdentite> liste = societes.findByFicheTypeAndFicheId(FICHE_CUSTOMERS, user.getCustomerId());
        if (liste.size() != 1) return null;
        Long societeId = liste.get(0).getId();
        return appartenanceRepository.findByUserIdAndSocieteId(user.getId(), societeId).isEmpty() ? null : societeId;
    }

    private boolean estGestionnaireDeLaSociete(User user, Long societeId) {
        return appartenanceRepository.findByUserIdAndSocieteId(user.getId(), societeId).stream()
                .flatMap(a -> a.getRoles().stream()).anyMatch(r -> ManagersService.ROLE_MANAGER.equals(r.getName()));
    }

    /**
     * Rattache le compte nouvellement créé à la société du registre de sa fiche (appartenance avec {@code societe_id} et
     * rôle de société), pour que les droits et la liste des membres le voient. Une fiche sans ligne de registre garde un
     * compte sans appartenance (comportement historique) ; une fiche à plusieurs sociétés est refusée. Le premier membre
     * d'une société en est d'office gestionnaire : la fiche est alors alignée.
     */
    private void rattacherASaSociete(User user, Long customerId, String... roleNames) {
        if (customerId == null) return;
        List<SocieteIdentite> liste = societes.findByFicheTypeAndFicheId(FICHE_CUSTOMERS, customerId);
        if (liste.isEmpty()) return;
        if (liste.size() > 1) {
            throw new IllegalStateException("Plusieurs sociétés du registre pour la fiche " + customerId + ".");
        }
        Set<String> rolesSociete = new java.util.HashSet<>();
        for (String nom : roleNames) {
            String canonique = nomDeRole(nom);
            if (ROLES_PORTAIL.contains(canonique)) rolesSociete.add(canonique);
        }
        if (rolesSociete.isEmpty()) rolesSociete.add("ROLE_CLIENT");
        Long societeId = liste.get(0).getId();
        if (appartenanceRepository.findBySocieteIdOrderById(societeId).isEmpty()) {
            // Premier membre de la societe : gestionnaire d'office, et son seul role de societe (pas de ROLE_CLIENT en plus).
            // Mais si la fiche a deja d'autres comptes (non rattaches a la societe), ce compte n'est pas « le premier » :
            // il ne devient pas gestionnaire et n'est pas rattache, comme une fiche sans registre. Ces comptes attendent
            // un rattrapage (rattacher les comptes existants de la fiche en reprenant leur role de fiche).
            boolean autresComptes = userRepository.findByCustomerId(customerId).stream()
                    .anyMatch(u -> !u.getId().equals(user.getId()));
            if (autresComptes) return;
            rolesSociete.clear();
        }
        Appartenance a = managers.ajouterUtilisateur(user.getId(), societeId, rolesSociete);
        a.setCustomerId(customerId);
        appartenanceRepository.save(a);
        // Un compte a une seule appartenance : sa fiche porte le tenant de l'appartenance (celui de la societe), pas
        // « le premier tenant de la base », sinon sa session n'aurait pas de societe active.
        if (a.getTenant() != null && (user.getTenant() == null || !a.getTenant().getId().equals(user.getTenant().getId()))
                && appartenanceRepository.findByUserIdOrderById(user.getId()).size() == 1) {
            user.setTenant(a.getTenant());
            userRepository.save(user);
        }
        if (a.getRoles().stream().anyMatch(r -> ManagersService.ROLE_MANAGER.equals(r.getName()))
                && user.getRoles().stream().noneMatch(PortalUserService::estGestionnaire)) {
            user.getRoles().removeIf(r -> r.getName() != null && "ROLE_CLIENT".equals(nomDeRole(r.getName())));
            user.getRoles().add(ensureRole("ROLE_GESTIONNAIRE"));
            userRepository.save(user);
        }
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

    /**
     * Rôle demandé. Seuls les rôles de société ({@link #ROLES_PORTAIL}) sont créés s'ils manquent (préfixés, de type
     * CLIENT) ; tout autre nom doit déjà exister, sinon refus (un rôle interne manquant ne devient jamais un rôle CLIENT).
     */
    private Role ensureRole(String name) {
        String nom = nomDeRole(name);
        if (!ROLES_PORTAIL.contains(nom)) {
            return roleRepository.findByName(nom)
                    .orElseThrow(() -> new IllegalArgumentException("Rôle inconnu : " + nom));
        }
        return roleRepository.findByName(nom).orElseGet(() -> {
            String sansPrefixe = nom.substring("ROLE_".length());
            String libelle = sansPrefixe.charAt(0) + sansPrefixe.substring(1).toLowerCase(Locale.ROOT);
            return roleRepository.save(new Role(nom, libelle, TYPE_ROLE_CLIENT));
        });
    }
}
