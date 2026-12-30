package com.logicielpourtous.site.features.clients;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.role.RoleRepository;
import com.logicielpourtous.site.features.user.Appartenance;
import com.logicielpourtous.site.features.user.AppartenanceRepository;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;

/**
 * Regles des managers d'une societe cliente : une societe a toujours au moins un manager ; le premier utilisateur
 * ajoute en est un d'office ; le statut de manager ne peut etre retire (ni le manager supprime) que s'il en reste un
 * autre, donc seulement si la societe compte au moins deux utilisateurs. L'autorisation de l'appelant est a sa charge.
 * <p>
 * Le comptage se fait sur les appartenances de la societe ({@code societe_id}). Chaque operation verrouille d'abord
 * la ligne de la societe ({@code FOR UPDATE}) : deux operations concurrentes sur une meme societe sont serialisees,
 * ce qui evite qu'elles retirent chacune « l'autre » manager.
 */
@Service
public class ManagersService {

    private static final Logger log = LoggerFactory.getLogger(ManagersService.class);

    /** Role manager d'une societe cliente (decision du proprietaire) : la seule source du nom. */
    public static final String ROLE_MANAGER = "ROLE_GESTIONNAIRE";

    /** Role de simple membre d'une societe cliente (V15). */
    public static final String ROLE_CLIENT = "ROLE_CLIENT";

    /** Role du manager d'une societe convertie en partenaire (V33) : porte les droits de depart du partenaire. */
    public static final String ROLE_MANAGER_PARTENAIRE = "ROLE_GESTIONNAIRE_PARTENAIRE";

    /**
     * Role dedie aux ecrans du partenaire principal (V35), donne d'office au premier gestionnaire du principal. Ne
     * suffit jamais seul (FicheAcces.peutGererEcransPrincipal exige aussi la societe principale).
     */
    public static final String ROLE_MANAGER_PRINCIPAL = "ROLE_GESTIONNAIRE_PRINCIPAL";

    /** Seul type de role attribuable via ce service (Role.type). */
    private static final String TYPE_ROLE_CLIENT = "CLIENT";

    private final AppartenanceRepository appartenances;
    private final UserRepository users;
    private final RoleRepository roles;
    private final TenantRepository tenants;
    private final JdbcTemplate jdbc;
    private final PartenaireReferentService referent;
    private final AutorisationCreationPartenairesService autorisationCreation;

    public ManagersService(AppartenanceRepository appartenances, UserRepository users, RoleRepository roles,
            TenantRepository tenants, JdbcTemplate jdbc, PartenaireReferentService referent,
            AutorisationCreationPartenairesService autorisationCreation) {
        this.referent = referent;
        this.autorisationCreation = autorisationCreation;
        this.appartenances = appartenances;
        this.users = users;
        this.roles = roles;
        this.tenants = tenants;
        this.jdbc = jdbc;
    }

    /**
     * Ajoute un utilisateur a une societe. S'il est le premier, il recoit d'office le role manager. Le tenant de
     * l'appartenance est celui du proprietaire de la societe ({@code societes_identites.proprietaire_tenant_id})
     * quand il est connu, sinon celui de l'utilisateur (comme a l'inscription d'un client).
     */
    @Transactional
    public Appartenance ajouterUtilisateur(Long userId, Long societeId, Set<String> rolesDemandes) {
        return ajouterUtilisateur(userId, societeId, rolesDemandes, null);
    }

    /**
     * Comme {@link #ajouterUtilisateur(Long, Long, Set)}, avec un tenant impose : quand la societe n'a pas de tenant
     * proprietaire, l'appartenance prend ce tenant (jamais celui de la fiche de la personne) ; quand elle en a un, le
     * tenant impose doit etre le sien.
     */
    @Transactional
    public Appartenance ajouterUtilisateur(Long userId, Long societeId, Set<String> rolesDemandes, Long tenantImpose) {
        exiger(userId, "L'utilisateur doit etre renseigne.");
        exiger(societeId, "La societe doit etre renseignee.");
        User user = users.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("Utilisateur inconnu : " + userId));
        Set<Role> rolesAAttribuer = new HashSet<>();
        for (String nom : rolesDemandes == null ? Set.<String>of() : rolesDemandes) {
            if (nom == null || nom.isBlank()) {
                throw new IllegalArgumentException("Un nom de role est vide.");
            }
            Role role = roles.findByName(nom)
                    .orElseThrow(() -> new IllegalArgumentException("Role inconnu : " + nom));
            // Garde anti-escalade : seuls les roles de type CLIENT sont attribuables (jamais ROLE_ADMIN, etc.).
            if (!TYPE_ROLE_CLIENT.equals(role.getType())) {
                throw new IllegalArgumentException("Role non attribuable a un client : " + nom);
            }
            rolesAAttribuer.add(role);
        }
        Long proprietaireTenantId = verrouillerSociete(societeId);
        Tenant tenant = determinerTenant(user, proprietaireTenantId, societeId, tenantImpose);

        List<Appartenance> membres = appartenances.findBySocieteIdOrderById(societeId);
        exigerAjoutSansEffetSurLePerimetrePartenaire(societeId, proprietaireTenantId, membres);
        if (membres.stream().anyMatch(a -> userId.equals(a.getUserId()))) {
            throw new IllegalStateException("L'utilisateur " + userId + " appartient deja a la societe " + societeId + ".");
        }
        if (membres.isEmpty()) {
            rolesAAttribuer.add(roleManager());
            if (estPartenairePrincipal(societeId) && proprietaireTenantId != null
                    && proprietaireTenantId.equals(tenant.getId())) {
                // Le premier gestionnaire du principal recoit le role dedie (jamais demande par l'appelant : la garde
                // ci-dessus refuse tout role d'un type autre que CLIENT).
                rolesAAttribuer.add(roles.findByName(ROLE_MANAGER_PRINCIPAL).orElseThrow(() -> new IllegalStateException(
                        "Le role " + ROLE_MANAGER_PRINCIPAL + " n'existe pas : migration V35 non appliquee.")));
            }
        }
        Appartenance a = new Appartenance();
        a.setUserId(userId);
        a.setTenant(tenant);
        a.setSocieteId(societeId);
        a.setRoles(rolesAAttribuer);
        Appartenance enregistree = appartenances.save(a);
        rolesAAttribuer.stream().filter(r -> ROLE_MANAGER_PRINCIPAL.equals(r.getName()))
                .forEach(r -> poserSurLaFicheSiSeuleAppartenance(user, r));
        return enregistree;
    }

    /**
     * Avec une seule appartenance, les autorites de la session viennent de la fiche du compte et non de
     * l'appartenance : le role y est donc pose aussi (meme modele que ROLE_ADMIN des comptes administrateurs). Avec
     * plusieurs appartenances, les roles de l'appartenance active s'appliquent et la fiche reste intacte.
     */
    private void poserSurLaFicheSiSeuleAppartenance(User user, Role role) {
        if (appartenances.findByUserIdOrderById(user.getId()).size() == 1) {
            user.getRoles().add(role);
            users.save(user);
        }
    }

    /**
     * Rattrapage idempotent : si personne dans la societe du partenaire principal n'a le role dedie, il est donne a ses
     * membres manager eligibles (appartenance, et fiche quand c'est leur seule appartenance). Echec ferme : rien si le
     * principal est introuvable, si la societe n'a pas de tenant proprietaire (avertissement), ou si la migration du
     * role n'est pas appliquee.
     *
     * @return le nombre de membres qui ont recu le role
     */
    @Transactional
    public int rattraperRolePrincipal() {
        Long principal = principalOuNull();
        Role dedie = roles.findByName(ROLE_MANAGER_PRINCIPAL).orElse(null);
        if (principal == null || dedie == null) {
            return 0;
        }
        Long proprietaire = proprietaireDuPrincipal(principal);
        if (proprietaire == null) {
            return 0;
        }
        List<Appartenance> membres = appartenances.findBySocieteIdOrderById(principal);
        if (membres.stream().anyMatch(a -> eligible(a, proprietaire, null) && porteLeRoleDedie(a))) {
            return 0;
        }
        int donnes = 0;
        for (Appartenance a : membres) {
            if (eligible(a, proprietaire, null) && !a.isRolePrincipalRevoque()) {
                a.getRoles().add(dedie);
                appartenances.save(a);
                users.findById(a.getUserId()).ifPresent(u -> poserSurLaFicheSiSeuleAppartenance(u, dedie));
                donnes++;
            }
        }
        return donnes;
    }

    /**
     * Vrai si la personne est manager eligible de la societe du partenaire principal (tenant proprietaire, compte actif,
     * roles effectifs). Faux si le principal est introuvable ou sans tenant proprietaire.
     */
    @Transactional
    public boolean estManagerDuPrincipal(Long userId) {
        return estManagerDuPrincipal(userId, null);
    }

    /**
     * Comme {@link #estManagerDuPrincipal(Long)}, mais pour une personne a appartenance unique, les roles de fiche
     * pris en compte sont {@code rolesDeFiche} (roles A VENIR, avant enregistrement) quand ils sont fournis.
     */
    @Transactional
    public boolean estManagerDuPrincipal(Long userId, Set<Role> rolesDeFiche) {
        Long principal = principalOuNull();
        if (userId == null || principal == null) {
            return false;
        }
        Long proprietaire = proprietaireDuPrincipal(principal);
        return proprietaire != null && appartenances.findBySocieteIdOrderById(principal).stream()
                .anyMatch(a -> userId.equals(a.getUserId()) && eligible(a, proprietaire, rolesDeFiche));
    }

    /**
     * Retire le role dedie du principal de toutes les appartenances de la personne et de sa fiche. Si {@code explicite} (case de
     * l'ADMIN), ses appartenances sont marquees « revoque » : le rattrapage ne le leur redonne pas.
     */
    @Transactional
    public void retirerRolePrincipal(Long userId, boolean explicite) {
        exiger(userId, "L'utilisateur doit etre renseigne.");
        List<Appartenance> siennes = appartenances.findByUserIdOrderById(userId);
        for (Appartenance a : siennes) {
            // La marque n'est posee que pour un retrait explicite de l'ADMIN : toute perte implicite laisse le rattrapage
            // rendre le role si la personne redevient eligible.
            if (explicite) {
                a.setRolePrincipalRevoque(true);
            }
            a.getRoles().removeIf(r -> ROLE_MANAGER_PRINCIPAL.equals(r.getName()));
        }
        appartenances.saveAll(siennes);
        users.findById(userId).ifPresent(u -> {
            u.getRoles().removeIf(r -> ROLE_MANAGER_PRINCIPAL.equals(r.getName()));
            users.save(u);
        });
    }

    private Long principalOuNull() {
        try {
            return referent.partenaireDefaut();
        }
        catch (PartenaireDefautAbsentException e) {
            return null;
        }
    }

    /** Tenant proprietaire du principal, relu sous verrou ; {@code null} (avertissement) si absent : echec ferme. */
    private Long proprietaireDuPrincipal(Long principal) {
        Long proprietaire;
        try {
            proprietaire = verrouillerSociete(principal);
        }
        catch (IllegalArgumentException e) {
            return null;
        }
        if (proprietaire == null) {
            log.warn("Partenaire principal (societe {}) sans tenant proprietaire : role dedie non accorde", principal);
        }
        return proprietaire;
    }

    private static boolean porteLeRoleDedie(Appartenance a) {
        return a.getRoles().stream().anyMatch(r -> ROLE_MANAGER_PRINCIPAL.equals(r.getName()));
    }

    /**
     * Membre manager du tenant proprietaire, compte actif ; avec une seule appartenance, ses roles effectifs sont ceux de
     * sa fiche : elle doit aussi porter le role manager.
     */
    private boolean eligible(Appartenance a, Long proprietaire, Set<Role> rolesDeFiche) {
        if (a.getTenant() == null || !proprietaire.equals(a.getTenant().getId()) || !estManager(a)) {
            return false;
        }
        User u = users.findById(a.getUserId()).orElse(null);
        if (u == null || !u.isActive()) {
            return false;
        }
        if (appartenances.findByUserIdOrderById(u.getId()).size() == 1) {
            return (rolesDeFiche != null ? rolesDeFiche : u.getRoles()).stream()
                    .anyMatch(r -> ROLE_MANAGER.equals(r.getName()));
        }
        return true;
    }

    /** Retire le role dedie des appartenances donnees ; de la fiche si la personne n'a que cette appartenance. */
    private void retirerRoleDedie(Long userId, List<Appartenance> siennes) {
        boolean seuleAppartenance = appartenances.findByUserIdOrderById(userId).size() == 1;
        // Perte implicite (retrait du statut de manager ou de la personne) : aucune marque de revocation. Le role
        // partenaire porte des droits : il part avec le statut de manager (appartenances ; fiche si seule appartenance).
        siennes.forEach(a -> a.getRoles().removeIf(ManagersService::roleDedie));
        if (seuleAppartenance) {
            Long societeId = siennes.isEmpty() ? null : siennes.get(0).getSocieteId();
            users.findById(userId).ifPresent(u -> {
                u.getRoles().removeIf(r -> ROLE_MANAGER_PRINCIPAL.equals(r.getName()));
                if (societeId != null && ficheDeLaSociete(u, societeId, siennes)) {
                    u.getRoles().removeIf(r -> ROLE_MANAGER_PARTENAIRE.equals(r.getName()));
                }
                users.save(u);
            });
        }
    }

    private static boolean roleDedie(Role r) {
        return ROLE_MANAGER_PRINCIPAL.equals(r.getName()) || ROLE_MANAGER_PARTENAIRE.equals(r.getName());
    }

    /** Vrai si la fiche du compte est sans fiche client ou designe la societe (sinon c'est celle d'un autre espace). */
    private boolean ficheDeLaSociete(User u, Long societeId, List<Appartenance> siennes) {
        return u.getCustomerId() == null || designeLaSociete(u.getCustomerId(), societeId, fichesDesAppartenances(siennes));
    }

    /**
     * Garde fermee : une societe partenaire dont des membres sont restes hors de son tenant proprietaire (societe
     * convertie de client en partenaire) ne recoit pas de nouveau membre par ce chemin, car l'appartenance creee serait
     * dans le tenant du partenaire et donnerait a n'importe quel membre ajoute son perimetre (fiches, schema). Le
     * partenaire d'une telle societe est ajoute par {@link #ajouterAppartenancePartenaire}.
     */
    private void exigerAjoutSansEffetSurLePerimetrePartenaire(Long societeId, Long proprietaireTenantId,
            List<Appartenance> membres) {
        if (proprietaireTenantId == null) {
            return;
        }
        boolean membreHorsTenant = membres.stream()
                .anyMatch(a -> a.getTenant() == null || !proprietaireTenantId.equals(a.getTenant().getId()));
        if (!membreHorsTenant) {
            return;
        }
        Integer partenaire = jdbc.queryForObject(
                "SELECT count(*) FROM societe_capacites WHERE societe_id = ? AND capacite = 'PARTENAIRE'", Integer.class,
                societeId);
        if (partenaire != null && partenaire > 0) {
            throw new IllegalStateException("La societe " + societeId + " est un partenaire dont des membres sont "
                    + "dans un autre tenant : l'ajout d'un utilisateur n'est pas possible par ce chemin.");
        }
    }

    /**
     * Ajoute a une personne l'appartenance « partenaire » d'une societe convertie de client en partenaire : meme societe,
     * tenant PROPRIETAIRE de la societe, roles manager et manager partenaire. Les autres appartenances de la personne
     * (son espace client chez le partenaire principal) ne sont pas touchees, et les autres membres de la societe non plus.
     * Refuse une societe sans tenant proprietaire, ou une personne deja membre de ce tenant pour cette societe.
     */
    @Transactional
    public Appartenance ajouterAppartenancePartenaire(Long userId, Long societeId) {
        exiger(userId, "L'utilisateur doit etre renseigne.");
        exiger(societeId, "La societe doit etre renseignee.");
        users.findById(userId).orElseThrow(() -> new IllegalArgumentException("Utilisateur inconnu : " + userId));
        Long proprietaireTenantId = verrouillerSociete(societeId);
        if (proprietaireTenantId == null) {
            throw new IllegalStateException("La societe " + societeId + " n'a pas de tenant proprietaire.");
        }
        Tenant tenant = tenants.findById(proprietaireTenantId).orElseThrow(() -> new IllegalStateException(
                "Le tenant proprietaire de la societe " + societeId + " est introuvable."));
        boolean dejaMembre = appartenances.findByUserIdAndSocieteId(userId, societeId).stream()
                .anyMatch(a -> a.getTenant() != null && proprietaireTenantId.equals(a.getTenant().getId()));
        if (dejaMembre) {
            throw new IllegalStateException("L'utilisateur " + userId + " a deja l'appartenance partenaire de la societe "
                    + societeId + ".");
        }
        Appartenance a = new Appartenance();
        a.setUserId(userId);
        a.setTenant(tenant);
        a.setSocieteId(societeId);
        Set<Role> attribues = new HashSet<>();
        attribues.add(roleManager());
        attribues.add(roles.findByName(ROLE_MANAGER_PARTENAIRE).orElseThrow(() -> new IllegalStateException(
                "Le role " + ROLE_MANAGER_PARTENAIRE + " n'existe pas : migration V33 non appliquee.")));
        a.setRoles(attribues);
        return appartenances.save(a);
    }

    /** Retire le statut de manager d'un utilisateur ; refuse s'il laisserait la societe sans manager. */
    @Transactional
    public void retirerRoleManager(Long userId, Long societeId) {
        retirerRoleManager(userId, societeId, null);
    }

    /**
     * Comme {@link #retirerRoleManager(Long, Long)}, limite aux appartenances du tenant donne (tous les tenants si
     * {@code null}) : les membres comptes, et les appartenances modifiees, sont ceux de ce tenant seulement.
     */
    @Transactional
    public void retirerRoleManager(Long userId, Long societeId, Long tenantId) {
        exiger(userId, "L'utilisateur doit etre renseigne.");
        exiger(societeId, "La societe doit etre renseignee.");
        verrouillerSociete(societeId);
        List<Appartenance> membres = membresDe(societeId, tenantId);
        List<Appartenance> siennes = membres.stream().filter(a -> userId.equals(a.getUserId())).toList();
        if (siennes.isEmpty()) {
            throw new IllegalArgumentException("L'utilisateur " + userId + " n'appartient pas a la societe " + societeId + ".");
        }
        if (siennes.stream().noneMatch(ManagersService::estManager)) {
            throw new IllegalStateException("L'utilisateur " + userId + " n'est pas manager de la societe " + societeId + ".");
        }
        if (nombreUtilisateurs(membres) < 2) {
            throw new DernierManagerException("La societe n'a qu'un seul utilisateur : son statut de manager ne peut pas etre retire.");
        }
        if (autresManagers(membres, userId, tenantId != null) < 1) {
            throw new DernierManagerException("Impossible de retirer le dernier manager : une societe doit toujours avoir un manager.");
        }
        retirerRoleDedie(userId, siennes);
        for (Appartenance a : siennes) {
            a.getRoles().removeIf(r -> ROLE_MANAGER.equals(r.getName()));
            appartenances.save(a);
        }
    }

    /**
     * Nomme manager un membre de la societe : sous le verrou de la societe, ses appartenances a cette societe recoivent
     * {@code ROLE_GESTIONNAIRE} et perdent {@code ROLE_CLIENT}. Sans effet s'il l'est deja.
     */
    @Transactional
    public void nommerManager(Long userId, Long societeId) {
        nommerManager(userId, societeId, null);
    }

    /** Comme {@link #nommerManager(Long, Long)}, limite aux appartenances du tenant donne (tous si {@code null}). */
    @Transactional
    public void nommerManager(Long userId, Long societeId, Long tenantId) {
        exiger(userId, "L'utilisateur doit etre renseigne.");
        exiger(societeId, "La societe doit etre renseignee.");
        Long proprietaire = verrouillerSociete(societeId);
        List<Appartenance> siennes = sienneDe(userId, societeId, tenantId);
        if (siennes.isEmpty()) {
            throw new IllegalArgumentException("L'utilisateur " + userId + " n'appartient pas a la societe " + societeId + ".");
        }
        Role manager = roleManager();
        // Dans une societe partenaire, le role partenaire porte les droits du manager : il est pose avec le role manager.
        // Seulement pour une societe partenaire (capacite PARTENAIRE) dont c'est ce role qui porte les droits (societe
        // convertie ou racine) : jamais pour une societe cliente ni pour une societe partenaire native, dont les droits
        // sont sur ROLE_GESTIONNAIRE.
        Role partenaire = proprietaire != null && societePartenaire(societeId)
                && autorisationCreation.roleManager(societeId).filter(ROLE_MANAGER_PARTENAIRE::equals).isPresent()
                ? roles.findByName(ROLE_MANAGER_PARTENAIRE).orElse(null) : null;
        boolean ajoutePartenaire = false;
        for (Appartenance a : siennes) {
            a.getRoles().removeIf(r -> ROLE_CLIENT.equals(r.getName()));
            a.getRoles().add(manager);
            if (partenaire != null && a.getTenant() != null && proprietaire.equals(a.getTenant().getId())) {
                a.getRoles().add(partenaire);
                ajoutePartenaire = true;
            }
            appartenances.save(a);
        }
        aligneLaFicheSiSeuleAppartenance(userId, societeId, manager, ajoutePartenaire ? partenaire : null);
    }

    /**
     * Retrograde un manager en simple client ({@code ROLE_CLIENT}) : meme garde que {@link #retirerRoleManager}
     * (verrou de la societe, {@link DernierManagerException} s'il laisserait la societe sans manager).
     */
    @Transactional
    public void retrograderManager(Long userId, Long societeId) {
        retrograderManager(userId, societeId, null);
    }

    /** Comme {@link #retrograderManager(Long, Long)}, limite aux appartenances du tenant donne (tous si {@code null}). */
    @Transactional
    public void retrograderManager(Long userId, Long societeId, Long tenantId) {
        retirerRoleManager(userId, societeId, tenantId);
        Role client = roles.findByName(ROLE_CLIENT).orElseThrow(
                () -> new IllegalStateException("Le role " + ROLE_CLIENT + " n'existe pas : migration V15 non appliquee."));
        for (Appartenance a : sienneDe(userId, societeId, tenantId)) {
            a.getRoles().add(client);
            appartenances.save(a);
        }
        aligneLaFicheSiSeuleAppartenance(userId, societeId, client, null);
    }

    /** Retire un utilisateur de la societe ; refuse si c'est son dernier manager. */
    @Transactional
    public void retirerUtilisateur(Long userId, Long societeId) {
        retirerUtilisateur(userId, societeId, null);
    }

    /**
     * Comme {@link #retirerUtilisateur(Long, Long)}, limite aux appartenances du tenant donne (tous si {@code null}) :
     * les appartenances de la personne dans un autre tenant ne sont ni comptees ni supprimees.
     */
    @Transactional
    public void retirerUtilisateur(Long userId, Long societeId, Long tenantId) {
        exiger(userId, "L'utilisateur doit etre renseigne.");
        exiger(societeId, "La societe doit etre renseignee.");
        verrouillerSociete(societeId);
        List<Appartenance> membres = membresDe(societeId, tenantId);
        List<Appartenance> siennes = membres.stream().filter(a -> userId.equals(a.getUserId())).toList();
        if (siennes.isEmpty()) {
            throw new IllegalArgumentException("L'utilisateur " + userId + " n'appartient pas a la societe " + societeId + ".");
        }
        if (siennes.stream().anyMatch(ManagersService::estManager) && autresManagers(membres, userId, tenantId != null) < 1) {
            throw new DernierManagerException("Impossible de retirer le dernier manager de la societe : "
                    + "nommez d'abord un autre manager.");
        }
        Set<Long> fichesDeLaSociete = fichesDesAppartenances(siennes);
        retirerRoleDedie(userId, siennes);
        appartenances.deleteAll(siennes);
        aligneLaFicheApresRetrait(userId, societeId, fichesDeLaSociete);
    }

    private List<Appartenance> membresDe(Long societeId, Long tenantId) {
        List<Appartenance> membres = appartenances.findBySocieteIdOrderById(societeId);
        if (tenantId == null) {
            return membres;
        }
        return membres.stream().filter(a -> a.getTenant() != null && tenantId.equals(a.getTenant().getId())).toList();
    }

    private List<Appartenance> sienneDe(Long userId, Long societeId, Long tenantId) {
        List<Appartenance> siennes = appartenances.findByUserIdAndSocieteId(userId, societeId);
        if (tenantId == null) {
            return siennes;
        }
        return siennes.stream().filter(a -> a.getTenant() != null && tenantId.equals(a.getTenant().getId())).toList();
    }

    private static void exiger(Object valeur, String message) {
        if (valeur == null) {
            throw new IllegalArgumentException(message);
        }
    }

    private static boolean estManager(Appartenance a) {
        return a.getRoles().stream().anyMatch(r -> ROLE_MANAGER.equals(r.getName()));
    }

    private static long nombreUtilisateurs(List<Appartenance> membres) {
        return membres.stream().map(Appartenance::getUserId).distinct().count();
    }

    /**
     * Nombre de personnes, autres que {@code userId}, qui sont manager ; avec {@code seulementActifs} (operations de
     * l'ecran des membres), seuls comptent les comptes actifs. Les chemins historiques (sans tenant) comptent tous les
     * managers, comme avant.
     */
    private long autresManagers(List<Appartenance> membres, Long userId, boolean seulementActifs) {
        return membres.stream().filter(ManagersService::estManager).map(Appartenance::getUserId)
                .filter(id -> !id.equals(userId)).collect(Collectors.toSet()).stream()
                .filter(id -> !seulementActifs || users.findById(id).map(User::isActive).orElse(false)).count();
    }

    private static final Set<String> NOMS_ROLES_DE_SOCIETE = Set.of(ROLE_CLIENT, ROLE_MANAGER);

    /** Nom prefixe {@code ROLE_} en majuscules (les anciens comptes portent encore des roles sans prefixe). */
    static String nomNormalise(String nom) {
        if (nom == null) {
            return "";
        }
        String net = nom.trim().toUpperCase(java.util.Locale.ROOT);
        return net.startsWith("ROLE_") ? net : "ROLE_" + net;
    }

    private static boolean roleDeSociete(Role r) {
        return NOMS_ROLES_DE_SOCIETE.contains(nomNormalise(r.getName()));
    }

    /**
     * Avec une seule appartenance, les autorites de la session viennent de la fiche : son role de societe (client ou
     * manager, prefixe ou non) est remplace par {@code nouveau}. Avec plusieurs, la fiche reste intacte.
     */
    private void aligneLaFicheSiSeuleAppartenance(Long userId, Long societeId, Role nouveau, Role partenaireAPoser) {
        if (appartenances.findByUserIdOrderById(userId).size() != 1) {
            return;
        }
        users.findById(userId).ifPresent(u -> {
            // Une fiche qui designe la fiche client d'une AUTRE societe n'est pas ecrite pour le compte de celle-ci.
            if (u.getCustomerId() != null && !designeLaSociete(u.getCustomerId(), societeId,
                    fichesDesAppartenances(appartenances.findByUserIdAndSocieteId(userId, societeId)))) {
                return;
            }
            u.getRoles().removeIf(ManagersService::roleDeSociete);
            u.getRoles().add(nouveau);
            if (partenaireAPoser != null) {
                u.getRoles().add(partenaireAPoser);
            }
            users.save(u);
        });
    }

    /** Vrai si la societe a la capacite PARTENAIRE. */
    private boolean societePartenaire(Long societeId) {
        Integer n = jdbc.queryForObject(
                "SELECT count(*) FROM societe_capacites WHERE societe_id = ? AND capacite = 'PARTENAIRE'", Integer.class,
                societeId);
        return n != null && n > 0;
    }

    private static Set<Long> fichesDesAppartenances(List<Appartenance> liste) {
        return liste.stream().map(Appartenance::getCustomerId).filter(java.util.Objects::nonNull)
                .collect(Collectors.toSet());
    }

    /** Vrai si la fiche client {@code customerId} est celle de la societe du registre {@code societeId}. */
    private boolean ficheDesigne(Long customerId, Long societeId) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM societes_identites WHERE id = ? "
                + "AND fiche_type = 'customers' AND fiche_id = ?", Integer.class, societeId, customerId);
        return n != null && n > 0;
    }

    /**
     * La fiche client designe la societe si elle est celle du registre ou celle que porte l'appartenance du compte dans
     * cette societe ({@code fichesDeLaSociete}, relevee avant toute suppression) : une societe sans pont reste ainsi
     * revocable. Une fiche qui ne designe ni l'un ni l'autre est celle d'un autre espace client.
     */
    private boolean designeLaSociete(Long customerId, Long societeId, Set<Long> fichesDeLaSociete) {
        return fichesDeLaSociete.contains(customerId) || ficheDesigne(customerId, societeId);
    }

    /**
     * Apres le retrait d'un membre, la fiche n'est ecrite que si elle est sans fiche client ou designe la societe quittee
     * ou l'unique societe restante (sinon c'est celle d'un autre espace client : intacte). Sans appartenance restante,
     * elle perd ses roles de societe et sa fiche client ; avec une seule restante, roles et tenant viennent de cette
     * appartenance (et la fiche client aussi si elle designait la societe quittee) ; avec plusieurs restantes, la fiche
     * garde ses roles mais perd une reference a la societe quittee.
     */
    private void aligneLaFicheApresRetrait(Long userId, Long societeId, Set<Long> fichesDeLaSociete) {
        List<Appartenance> restantes = appartenances.findByUserIdOrderById(userId);
        users.findById(userId).ifPresent(u -> {
            Long cid = u.getCustomerId();
            boolean designeQuittee = cid != null && designeLaSociete(cid, societeId, fichesDeLaSociete);
            if (restantes.size() > 1) {
                if (designeQuittee) {
                    u.setCustomerId(null);
                    users.save(u);
                }
                return;
            }
            Appartenance reste = restantes.isEmpty() ? null : restantes.get(0);
            boolean designeRestante = cid != null && reste != null && !designeQuittee
                    && (cid.equals(reste.getCustomerId())
                            || (reste.getSocieteId() != null && ficheDesigne(cid, reste.getSocieteId())));
            if (cid != null && !designeQuittee && !designeRestante) {
                return;
            }
            u.getRoles().removeIf(ManagersService::roleDeSociete);
            // Roles dedies (principal, partenaire) : recalcules depuis l'appartenance restante, ni perdus ni residuels.
            u.getRoles().removeIf(ManagersService::roleDedie);
            if (reste == null) {
                u.setCustomerId(null);
            }
            else {
                reste.getRoles().stream().filter(r -> roleDeSociete(r) || roleDedie(r))
                        .forEach(r -> u.getRoles().add(r));
                if (!designeRestante) {
                    u.setCustomerId(reste.getCustomerId());
                }
                if (reste.getTenant() != null) {
                    u.setTenant(reste.getTenant());
                }
            }
            users.save(u);
        });
    }

    /** Societe du partenaire principal du serveur ; faux si le principal n'est pas determinable. */
    private boolean estPartenairePrincipal(Long societeId) {
        try {
            return societeId.equals(referent.partenaireDefaut());
        }
        catch (PartenaireDefautAbsentException e) {
            return false;
        }
    }

    private Role roleManager() {
        return roles.findByName(ROLE_MANAGER).orElseThrow(
                () -> new IllegalStateException("Le role " + ROLE_MANAGER + " n'existe pas : migration V15 non appliquee."));
    }

    /** Verrouille la ligne de la societe (existence verifiee) et rend son tenant proprietaire (peut etre nul). */
    private Long verrouillerSociete(Long societeId) {
        List<Long> lignes = jdbc.query("SELECT proprietaire_tenant_id FROM societes_identites WHERE id = ? FOR UPDATE",
                (rs, i) -> rs.getObject(1, Long.class), societeId);
        if (lignes.isEmpty()) {
            throw new IllegalArgumentException("Societe inconnue : " + societeId);
        }
        return lignes.get(0);
    }

    private Tenant determinerTenant(User user, Long proprietaireTenantId, Long societeId, Long tenantImpose) {
        if (tenantImpose != null && proprietaireTenantId != null && !tenantImpose.equals(proprietaireTenantId)) {
            throw new IllegalStateException("Le tenant impose n'est pas celui de la societe " + societeId + ".");
        }
        if (proprietaireTenantId == null && tenantImpose != null) {
            return tenants.findById(tenantImpose).orElseThrow(() -> new IllegalStateException(
                    "Le tenant impose pour la societe " + societeId + " est introuvable."));
        }
        if (proprietaireTenantId != null) {
            return tenants.findById(proprietaireTenantId).orElseThrow(() -> new IllegalStateException(
                    "Le tenant proprietaire de la societe " + societeId + " est introuvable."));
        }
        if (user.getTenant() == null) {
            throw new IllegalStateException("Ni la societe " + societeId + " ni l'utilisateur " + user.getId()
                    + " n'ont de tenant : appartenance impossible.");
        }
        return user.getTenant();
    }
}
