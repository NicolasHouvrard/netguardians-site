package com.logicielpourtous.site.features.clients;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

import com.logicielpourtous.site.features.commun.ServerRole;
import com.logicielpourtous.site.features.commun.ServerRoleProperties;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.identite.IdentiteSociete;
import com.logicielpourtous.site.features.identite.NumerosSociete;
import com.logicielpourtous.site.features.identite.RegistreSocietes;
import com.logicielpourtous.site.features.identite.SocieteDejaConnueException;
import com.logicielpourtous.site.features.identite.SocieteIdentite;
import com.logicielpourtous.site.features.identite.SocieteIdentiteRepository;
import com.logicielpourtous.site.features.identite.TypeSociete;
import com.logicielpourtous.site.features.role.AdminServeur;
import com.logicielpourtous.site.features.role.RoleRepository;
import com.logicielpourtous.site.features.user.Appartenance;
import com.logicielpourtous.site.features.user.AppartenanceRepository;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante;

/**
 * Activation de la société globale du Maître comme racine des partenaires : elle cumule alors les capacités GLOBALE et
 * PARTENAIRE, son tenant propriétaire est le tenant PUBLIC (celui de l'administrateur courant, schéma {@code public}),
 * et l'administrateur courant en devient le manager partenaire. Les droits de départ du modèle, plus
 * {@link #DROIT_CREER_PARTENAIRES}, sont posés au plafond et au rôle manager partenaire ; l'état est ACTIF.
 *
 * <p>Aucun tenant n'est créé : la racine utilise le tenant public. L'identité est toujours celle de la session (jamais
 * un paramètre) ; l'appelant doit détenir le rôle ADMIN Serveur et le serveur doit être le Maître. Tous les refus sont
 * tranchés AVANT la première écriture, sous verrou de la ligne de la société. Tout se passe dans une seule
 * transaction, y compris la capacité PARTENAIRE ET le tenant propriétaire (sans propriétaire, le périmètre partenaire
 * serait accordé à n'importe quel tenant). Idempotent : un second appel ne fait rien. Aucune donnée personnelle n'est
 * journalisée.
 */
@Service
public class ActivationRacineService {

	/** Droit de créer des partenaires, posé à la racine seulement (jamais dans le modèle des nouveaux partenaires). */
	public static final String DROIT_CREER_PARTENAIRES = "partenaires.creer";

	private static final String SCHEMA_PUBLIC = "public";

	private static final int MAX = 255;

	/** Société à déclarer au registre puis à activer. */
	public record DeclarationRacine(String siren, String tva, String raisonSociale) {
	}

	/** Issues fermées d'une activation. */
	public enum Issue {
		ACTIVEE, DEJA_ACTIVE, REFUSEE
	}

	/** Résultat : l'identifiant de la société n'est renseigné que si l'issue n'est pas un refus. */
	public record ResultatRacine(Issue issue, Long societeId) {
	}

	private static final ResultatRacine REFUS = new ResultatRacine(Issue.REFUSEE, null);

	private final IdentiteContrat identite;

	private final ServerRoleProperties role;

	private final TenantRepository tenants;

	private final RegistreSocietes registre;

	private final SocieteIdentiteRepository societes;

	private final CapaciteSocieteRepository capacites;

	private final LienClientRepository liens;

	private final SocieteGlobaleService globale;

	private final CreationPartenaireService creation;

	private final ManagersService managers;

	private final AppartenanceRepository appartenances;

	private final DroitsService droits;

	private final ModeleDroitsPartenaireService modele;

	private final EtatPartenaireRepository etats;

	private final RoleRepository roles;

	private final PlafondClientRepository plafonds;

	private final ReglageManagerRepository reglages;

	private final JdbcTemplate jdbc;

	ActivationRacineService(IdentiteContrat identite, ServerRoleProperties role, TenantRepository tenants,
			RegistreSocietes registre, SocieteIdentiteRepository societes, CapaciteSocieteRepository capacites,
			LienClientRepository liens, SocieteGlobaleService globale, CreationPartenaireService creation,
			ManagersService managers, AppartenanceRepository appartenances, DroitsService droits,
			ModeleDroitsPartenaireService modele, EtatPartenaireRepository etats, RoleRepository roles, PlafondClientRepository plafonds,
			ReglageManagerRepository reglages, JdbcTemplate jdbc) {
		this.identite = identite;
		this.role = role;
		this.tenants = tenants;
		this.registre = registre;
		this.societes = societes;
		this.capacites = capacites;
		this.liens = liens;
		this.globale = globale;
		this.creation = creation;
		this.managers = managers;
		this.appartenances = appartenances;
		this.droits = droits;
		this.modele = modele;
		this.etats = etats;
		this.roles = roles;
		this.plafonds = plafonds;
		this.reglages = reglages;
		this.jdbc = jdbc;
	}

	/**
	 * Déclare la société au registre si elle y est absente, la désigne société globale puis l'active comme racine.
	 * Refus (rien d'écrit) : serveur non-Maître, appelant sans rôle ADMIN Serveur, tenant de l'administrateur autre
	 * que le tenant public, identité invalide ou étrangère, société cliente ou ayant un autre tenant propriétaire.
	 */
	@Transactional
	public ResultatRacine declarerEtActiver(DeclarationRacine d) {
		Long tenantPublic = appelantAutorise();
		if (tenantPublic == null || d == null) {
			return REFUS;
		}
		String raison = d.raisonSociale() == null ? "" : d.raisonSociale().strip();
		if (raison.isEmpty() || raison.length() > MAX) {
			return REFUS;
		}
		IdentiteSociete identiteSociete;
		try {
			String siren = NumerosSociete.chiffres(d.siren());
			String tva = NumerosSociete.tva(d.tva());
			if (tva == null && siren != null && NumerosSociete.sirenValide(siren)) {
				tva = NumerosSociete.tvaFrancaise(siren);
			}
			identiteSociete = IdentiteSociete.depuis(siren, null, tva);
		}
		catch (RuntimeException e) {
			return REFUS;
		}
		if (identiteSociete.etrangere()) {
			return REFUS;
		}
		Optional<SocieteIdentite> existante = registre.trouver(identiteSociete);
		Long societeId;
		if (existante.isPresent()) {
			societeId = existante.get().getId();
		}
		else {
			// Une autre société est déjà globale : refus AVANT d'écrire la nouvelle société au registre.
			if (globale.societeGlobaleId().isPresent()) {
				return REFUS;
			}
			// Société vierge : ni capacité, ni lien, ni tenant propriétaire (le préalable de la désignation).
			try {
				societeId = registre.enregistrer(TypeSociete.PARTENAIRE, identiteSociete, null).getId();
			}
			catch (SocieteDejaConnueException e) {
				return REFUS;
			}
		}
		ResultatRacine r = activer(societeId, tenantPublic);
		if (r.issue() == Issue.REFUSEE && existante.isEmpty()) {
			// Filet : un refus tardif ne doit pas laisser la société fraîchement déclarée au registre.
			TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
		}
		return r;
	}

	/** Active comme racine la société globale déjà désignée sur ce Maître ; refus si elle n'existe pas. */
	@Transactional
	public ResultatRacine activerRacineExistante() {
		Long tenantPublic = appelantAutorise();
		if (tenantPublic == null) {
			return REFUS;
		}
		return globale.societeGlobaleSurMaitre().map(id -> activer(id, tenantPublic)).orElse(REFUS);
	}

	/**
	 * Identifiant du tenant public (celui de l'administrateur courant) si l'appelant est autorisé ; {@code null}
	 * sinon (Maître seulement, rôle ADMIN Serveur, tenant de schéma {@code public}).
	 */
	private Long appelantAutorise() {
		if (role.getRole() != ServerRole.MASTER) {
			return null;
		}
		IdentiteCourante courante;
		try {
			courante = identite.courante();
		}
		catch (IllegalStateException e) {
			return null;
		}
		if (courante.userId() == null || courante.tenantId() == null || !courante.roles().contains(AdminServeur.ROLE)) {
			return null;
		}
		return tenants.findById(courante.tenantId())
			.filter(t -> SCHEMA_PUBLIC.equals(t.getSchemaName()))
			.map(Tenant::getId)
			.orElse(null);
	}

	private ResultatRacine activer(Long societeId, Long tenantPublic) {
		Long userId = identite.courante().userId();
		// Verrou de la ligne de la société : une activation ou une conversion concurrente attend la fin.
		List<Long> verrou = jdbc.queryForList("SELECT id FROM societes_identites WHERE id = ? FOR UPDATE", Long.class,
				societeId);
		SocieteIdentite societe = verrou.isEmpty() ? null : societes.findById(societeId).orElse(null);
		if (societe == null) {
			return REFUS;
		}

		// Tous les refus métier sont tranchés AVANT la première écriture.
		boolean estGlobale = capacites.existsBySocieteIdAndCapacite(societeId, TypeCapacite.GLOBALE);
		boolean estPartenaire = capacites.existsBySocieteIdAndCapacite(societeId, TypeCapacite.PARTENAIRE);
		if (capacites.existsBySocieteIdAndCapacite(societeId, TypeCapacite.CLIENT)
				|| liens.findByClientSocieteId(societeId).isPresent()) {
			return REFUS;
		}
		if (estPartenaire && !estGlobale) {
			return REFUS; // partenaire ordinaire : la racine n'est jamais une conversion
		}
		Long proprietaire = societe.getProprietaireTenantId();
		if (proprietaire != null && !proprietaire.equals(tenantPublic)) {
			return REFUS;
		}
		Optional<Long> autreGlobale = globale.societeGlobaleId().filter(id -> !id.equals(societeId));
		if (autreGlobale.isPresent()) {
			return REFUS;
		}
		if (!estGlobale && !globale.estEligible(societeId)) {
			return REFUS;
		}

		Set<String> depart = new HashSet<>(modele.droits());
		depart.add(DROIT_CREER_PARTENAIRES);
		boolean droitsPoses = droitsComplets(societeId, depart);
		List<Appartenance> siennes = appartenances.findByUserIdAndSocieteId(userId, societeId)
			.stream()
			.filter(a -> a.getTenant() != null && tenantPublic.equals(a.getTenant().getId()))
			.toList();
		boolean manager = siennes.stream().anyMatch(ActivationRacineService::porteLeRoleManagerPartenaire);
		boolean etatPose = etats.existsById(societeId);
		if (estGlobale && estPartenaire && tenantPublic.equals(proprietaire) && droitsPoses && manager && etatPose
				&& droits.autorise(userId, societeId, DROIT_CREER_PARTENAIRES)) {
			return new ResultatRacine(Issue.DEJA_ACTIVE, societeId);
		}

		// Écritures, dans l'ordre imposé : la désignation exige une société vierge (avant PARTENAIRE et le tenant) ;
		// la capacité PARTENAIRE et le tenant propriétaire sont écrits ensemble, dans cette même transaction.
		if (!estGlobale) {
			globale.designer(societeId);
		}
		if (!estPartenaire) {
			creation.ajouterCapacitePartenaire(societeId);
		}
		if (proprietaire == null) {
			societe.setProprietaireTenantId(tenantPublic);
			societes.saveAndFlush(societe);
		}
		if (!manager) {
			if (siennes.isEmpty()) {
				managers.ajouterAppartenancePartenaire(userId, societeId);
			}
			else {
				// Déjà membre du tenant public : on ajoute le rôle à l'appartenance existante, sans la dupliquer.
				Appartenance a = siennes.get(0);
				a.getRoles().add(roles.findByName(ManagersService.ROLE_MANAGER_PARTENAIRE).orElseThrow(
						() -> new IllegalStateException("Le rôle " + ManagersService.ROLE_MANAGER_PARTENAIRE
								+ " n'existe pas : migration V33 non appliquée.")));
				appartenances.saveAndFlush(a);
			}
		}
		if (!droitsPoses) {
			droits.ajouterAuPlafondEtAuRole(societeId, ManagersService.ROLE_MANAGER_PARTENAIRE, depart);
		}
		if (!etatPose) {
			creation.initialiserEtat(societeId);
		}
		return new ResultatRacine(Issue.ACTIVEE, societeId);
	}

	private static boolean porteLeRoleManagerPartenaire(Appartenance a) {
		return a.getRoles().stream().anyMatch(r -> ManagersService.ROLE_MANAGER_PARTENAIRE.equals(r.getName()));
	}

	/** Chaque droit de départ est au plafond ET accordé au rôle manager partenaire. */
	private boolean droitsComplets(Long societeId, Set<String> depart) {
		Set<String> plafond = plafonds.findByClientSocieteId(societeId).stream().map(PlafondClient::getDroit)
			.collect(Collectors.toSet());
		Set<String> accordes = reglages.findByClientSocieteIdAndRoleNom(societeId, ManagersService.ROLE_MANAGER_PARTENAIRE)
			.stream()
			.map(ReglageManager::getDroit)
			.collect(Collectors.toSet());
		return plafond.containsAll(depart) && accordes.containsAll(depart);
	}

}
