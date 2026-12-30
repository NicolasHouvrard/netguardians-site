package com.logicielpourtous.site.features.clients;

import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import org.springframework.security.core.authority.SimpleGrantedAuthority;

import com.logicielpourtous.site.features.commun.ServerRole;
import com.logicielpourtous.site.features.portal.PortalUserService;
import com.logicielpourtous.site.features.role.AdminServeur;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.user.Appartenance;
import com.logicielpourtous.site.features.user.AppartenanceRepository;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante;

/**
 * Gestion des membres de la societe de la session par son gestionnaire. La societe et le tenant viennent TOUJOURS de
 * l'identite de la session ({@link IdentiteContrat#courante()}), jamais d'un parametre ; le membre vise est designe par
 * l'identifiant de son appartenance, verifie dans cette societe et ce tenant avant toute ecriture. Seul un gestionnaire
 * de la societe (dans ce tenant) peut lire ou modifier ; toute autre situation (collaborateur simple, appartenance d'une
 * autre societe ou d'un autre tenant, appartenance inexistante) donne la meme {@link AccesMembresRefuseException}.
 * <p>
 * Les ecritures passent par {@link ManagersService} (protection du dernier gestionnaire, role de societe unique) et sont
 * serialisees par le verrou de la ligne de la societe, pris avant toute lecture : deux operations concurrentes ne
 * laissent jamais la societe sans gestionnaire. Le retrait supprime l'appartenance, jamais le compte.
 */
@Service
public class MembresSocieteService {

    public enum RoleMembre { COLLABORATEUR, GESTIONNAIRE }

    /** Un membre tel qu'affiche : {@code moi} marque l'appartenance de l'utilisateur courant. */
    public record Membre(Long appartenanceId, Long userId, String nom, String email, String role, boolean actif,
            boolean moi) {
    }

    private record Session(Long userId, Long societeId, Long tenantId, java.util.Set<String> roles, String roleServeur) {
    }

    private final IdentiteContrat identite;
    private final ManagersService managers;
    private final AppartenanceRepository appartenances;
    private final UserRepository users;
    private final JdbcTemplate jdbc;

    public MembresSocieteService(IdentiteContrat identite, ManagersService managers,
            AppartenanceRepository appartenances, UserRepository users, JdbcTemplate jdbc) {
        this.identite = identite;
        this.managers = managers;
        this.appartenances = appartenances;
        this.users = users;
        this.jdbc = jdbc;
    }

    /** Membres de la societe et du tenant de la session ; reserve a un gestionnaire. */
    @Transactional(readOnly = true)
    public List<Membre> lister() {
        Session s = session();
        exigerGestionnaire(s);
        return appartenances.findBySocieteIdOrderById(s.societeId()).stream()
                .filter(a -> dansLeTenant(a, s.tenantId()))
                .map(a -> versMembre(a, s))
                .toList();
    }

    /** Fait d'un collaborateur un gestionnaire (sans effet s'il l'est deja). */
    @Transactional
    public void elever(Long appartenanceId) {
        Session s = session();
        verrouiller(s);
        exigerGestionnaire(s);
        Appartenance cible = cible(s, appartenanceId);
        if (!estGestionnaire(cible)) {
            managers.nommerManager(cible.getUserId(), s.societeId(), s.tenantId());
        }
    }

    /** Fait d'un gestionnaire un collaborateur ; {@link DernierManagerException} si c'est le dernier. */
    @Transactional
    public void retrograder(Long appartenanceId) {
        Session s = session();
        verrouiller(s);
        exigerGestionnaire(s);
        Appartenance cible = cible(s, appartenanceId);
        if (estGestionnaire(cible)) {
            managers.retrograderManager(cible.getUserId(), s.societeId(), s.tenantId());
        }
    }

    /** Retire un membre de la societe (son compte est conserve) ; {@link DernierManagerException} si c'est le dernier gestionnaire. */
    @Transactional
    public void retirer(Long appartenanceId) {
        Session s = session();
        verrouiller(s);
        exigerGestionnaire(s);
        Appartenance cible = cible(s, appartenanceId);
        managers.retirerUtilisateur(cible.getUserId(), s.societeId(), s.tenantId());
    }

    private Session session() {
        IdentiteCourante id;
        try {
            id = identite.courante();
        }
        catch (IllegalStateException e) {
            throw new AccesMembresRefuseException();
        }
        if (id == null || id.userId() == null || id.societeId() == null || id.tenantId() == null) {
            throw new AccesMembresRefuseException();
        }
        return new Session(id.userId(), id.societeId(), id.tenantId(), id.roles(), String.valueOf(id.roleServeur()));
    }

    /** Verrou de la societe, pris avant toute lecture : les controles ci-dessous voient l'etat serialise. */
    private void verrouiller(Session s) {
        List<Long> lignes = jdbc.query("SELECT id FROM societes_identites WHERE id = ? FOR UPDATE",
                (rs, i) -> rs.getLong(1), s.societeId());
        if (lignes.isEmpty()) {
            throw new AccesMembresRefuseException();
        }
    }

    private void exigerGestionnaire(Session s) {
        boolean gestionnaire = appartenances.findByUserIdAndSocieteId(s.userId(), s.societeId()).stream()
                .anyMatch(a -> dansLeTenant(a, s.tenantId()) && estGestionnaire(a));
        if (!gestionnaire) {
            throw new AccesMembresRefuseException();
        }
    }

    private Appartenance cible(Session s, Long appartenanceId) {
        if (appartenanceId == null) {
            throw new AccesMembresRefuseException();
        }
        Appartenance a = appartenances.findById(appartenanceId)
                .filter(x -> s.societeId().equals(x.getSocieteId()) && dansLeTenant(x, s.tenantId()))
                .orElseThrow(AccesMembresRefuseException::new);
        if (compteReserve(a, s)) {
            throw new AccesMembresRefuseException();
        }
        return a;
    }

    /**
     * Compte qu'un gestionnaire de societe ne modifie pas : compte protege (administrateur du serveur) ou compte portant,
     * sur sa fiche ou sur une appartenance, un role qui n'est ni un role de societe ni un role de partenaire.
     */
    private boolean compteReserve(Appartenance a, Session s) {
        User u = users.findById(a.getUserId()).orElse(null);
        if (u == null) {
            return true;
        }
        List<Appartenance> siennes = appartenances.findByUserIdOrderById(u.getId());
        if (u.getCustomerId() != null && !ficheDeLaSociete(u.getCustomerId(), s.societeId())) {
            return true;
        }
        ServerRole serveur;
        try {
            serveur = ServerRole.valueOf(s.roleServeur());
        }
        catch (RuntimeException e) {
            serveur = ServerRole.MASTER;
        }
        List<SimpleGrantedAuthority> droits = s.roles().stream().map(SimpleGrantedAuthority::new).toList();
        if (AdminServeur.compteProtege(u.getRoles(), siennes.stream().map(Appartenance::getRoles).toList(), droits,
                serveur)) {
            return true;
        }
        return !tousRolesAdmis(u.getRoles()) || siennes.stream().anyMatch(x -> !tousRolesAdmis(x.getRoles()));
    }

    /** Vrai si la fiche client designe la societe de la session (sinon le compte releve d'un autre espace client). */
    private boolean ficheDeLaSociete(Long customerId, Long societeId) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM societes_identites WHERE id = ? "
                + "AND fiche_type = 'customers' AND fiche_id = ?", Integer.class, societeId, customerId);
        return n != null && n > 0;
    }

    private static boolean tousRolesAdmis(java.util.Collection<Role> roles) {
        return roles.stream().allMatch(r -> r.getName() != null
                && (ROLES_DE_SOCIETE.contains(PortalUserService.nomDeRole(r.getName())) || "PARTENAIRE".equals(r.getType())));
    }

    private static final java.util.Set<String> ROLES_DE_SOCIETE = java.util.Set.of(ManagersService.ROLE_CLIENT,
            ManagersService.ROLE_MANAGER);

    private Membre versMembre(Appartenance a, Session s) {
        User u = users.findById(a.getUserId()).orElse(null);
        RoleMembre role = estGestionnaire(a) ? RoleMembre.GESTIONNAIRE : RoleMembre.COLLABORATEUR;
        return new Membre(a.getId(), a.getUserId(), u == null ? null : u.getFullName(), u == null ? null : u.getEmail(),
                role.name(), u != null && u.isActive(), s.userId().equals(a.getUserId()));
    }

    private static boolean dansLeTenant(Appartenance a, Long tenantId) {
        return a.getTenant() != null && tenantId.equals(a.getTenant().getId());
    }

    private static boolean estGestionnaire(Appartenance a) {
        return a.getRoles().stream().anyMatch(r -> ManagersService.ROLE_MANAGER.equals(r.getName()));
    }
}
