package com.logicielpourtous.site.features.clients;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Interrupteur du droit {@code partenaires.creer} d'un partenaire (appelé par le contrat de gestion, garde ADMIN du
 * Maître déjà faite). Tout se passe dans une seule transaction, sous verrou de la ligne de la société.
 *
 * <p>Parent d'un partenaire : son partenaire référent (le lien client dont il est le client, car une société convertie
 * reste cliente de son parent) ; à défaut, la racine (société globale), parent implicite des partenaires natifs. Sans
 * l'un ni l'autre, l'accord est refusé (échec fermé). Un fils n'a jamais plus que son parent : accorder exige que le
 * droit soit au plafond du parent.
 *
 * <p>Rôle qui porte le droit, selon les marqueurs durables de la migration V40 (échec fermé) : société convertie
 * (réglage déjà posé pour ROLE_GESTIONNAIRE_PARTENAIRE, membre qui détient ce rôle, ou membre d'un tenant autre que le
 * tenant propriétaire) : ROLE_GESTIONNAIRE_PARTENAIRE ; société native (un réglage de départ existe pour
 * ROLE_GESTIONNAIRE) : ROLE_GESTIONNAIRE ; origine indécidable : plafond seulement (le droit reste alors sans effet).
 */
@Service
class AutorisationCreationPartenairesService {

	static final String DROIT = ActivationRacineService.DROIT_CREER_PARTENAIRES;

	private final DroitsService droits;

	private final CapaciteSocieteRepository capacites;

	private final LienClientRepository liens;

	private final SocieteGlobaleService globale;

	private final PlafondClientRepository plafonds;

	private final ReglageManagerRepository reglages;

	private final JdbcTemplate jdbc;

	AutorisationCreationPartenairesService(DroitsService droits, CapaciteSocieteRepository capacites,
			LienClientRepository liens, SocieteGlobaleService globale, PlafondClientRepository plafonds,
			ReglageManagerRepository reglages, JdbcTemplate jdbc) {
		this.droits = droits;
		this.capacites = capacites;
		this.liens = liens;
		this.globale = globale;
		this.plafonds = plafonds;
		this.reglages = reglages;
		this.jdbc = jdbc;
	}

	/** Vrai si une opération a été écrite (faux si déjà dans l'état demandé : idempotent). */
	@Transactional
	boolean autoriser(Long societeId, boolean autoriser) {
		if (societeId == null) {
			throw new IllegalArgumentException("La société partenaire doit être renseignée.");
		}
		List<Long> verrou = jdbc.queryForList("SELECT id FROM societes_identites WHERE id = ? FOR UPDATE", Long.class,
				societeId);
		if (verrou.isEmpty() || !capacites.existsBySocieteIdAndCapacite(societeId, TypeCapacite.PARTENAIRE)) {
			throw new IllegalArgumentException("Société partenaire inconnue ou sans capacité partenaire.");
		}
		boolean racine = capacites.existsBySocieteIdAndCapacite(societeId, TypeCapacite.GLOBALE);
		if (!autoriser) {
			if (racine) {
				throw new IllegalStateException("Cette opération n'est pas possible pour cette société.");
			}
			boolean present = plafonds.existsByClientSocieteIdAndDroit(societeId, DROIT)
					|| reglages.existsByClientSocieteIdAndDroit(societeId, DROIT);
			if (present) {
				droits.retirerDroit(societeId, DROIT);
			}
			return present;
		}
		if (!racine) {
			Long parent = parent(societeId)
				.orElseThrow(() -> new IllegalStateException("Cette opération n'est pas possible pour cette société."));
			if (!plafonds.existsByClientSocieteIdAndDroit(parent, DROIT)) {
				throw new IllegalStateException("Cette opération n'est pas possible pour cette société.");
			}
		}
		boolean dejaAuPlafond = plafonds.existsByClientSocieteIdAndDroit(societeId, DROIT);
		Optional<String> role = roleManager(societeId);
		boolean dejaAuRole = role.isPresent()
				&& reglages.findByClientSocieteIdAndRoleNom(societeId, role.get()).stream().anyMatch(r -> DROIT.equals(r.getDroit()));
		boolean porteurEnTrop = role.isPresent()
				&& List.of(ManagersService.ROLE_MANAGER, ManagersService.ROLE_MANAGER_PARTENAIRE).stream()
					.filter(r -> !r.equals(role.get()))
					.anyMatch(r -> reglages.findByClientSocieteIdAndRoleNom(societeId, r).stream()
						.anyMatch(g -> DROIT.equals(g.getDroit())));
		if (dejaAuPlafond && !porteurEnTrop && (role.isEmpty() || dejaAuRole)) {
			return false;
		}
		if (role.isPresent()) {
			droits.ajouterAuPlafondEtAuRole(societeId, role.get(), Set.of(DROIT));
			// Jamais deux rôles porteurs : l'affichage et l'application (DroitsService.autorise) restent d'accord.
			for (String autre : List.of(ManagersService.ROLE_MANAGER, ManagersService.ROLE_MANAGER_PARTENAIRE)) {
				if (!autre.equals(role.get())) {
					reglages.deleteByClientSocieteIdAndRoleNomAndDroit(societeId, autre, DROIT);
				}
			}
			reglages.flush();
		}
		else {
			droits.ajouterAuPlafond(societeId, Set.of(DROIT));
		}
		return true;
	}

	/** Partenaire référent (lien client) ; à défaut la racine ; sinon vide. Jamais la société elle-même. */
	private Optional<Long> parent(Long societeId) {
		Optional<Long> parent = liens.findByClientSocieteId(societeId).map(LienClient::getPartenaireSocieteId);
		if (parent.isEmpty()) {
			parent = globale.societeGlobaleId();
		}
		return parent.filter(p -> !p.equals(societeId));
	}

	/** Rôle manager qui porte les droits partenaire de la société, selon les marqueurs durables de V40 ; vide si indécidable. */
	private Optional<String> roleManager(Long societeId) {
		if (reglageDeConversion(societeId) || membreAvecRole(societeId)
				|| membreAutreTenant(societeId)) {
			return Optional.of(ManagersService.ROLE_MANAGER_PARTENAIRE);
		}
		if (departNatif(societeId)) {
			return Optional.of(ManagersService.ROLE_MANAGER);
		}
		return Optional.empty();
	}

	/**
	 * Marqueur de conversion, comme V40 : tout réglage de ROLE_GESTIONNAIRE_PARTENAIRE autre que le droit géré ici (qui
	 * ne doit pas se confirmer lui-même), {@code demandes.*} compris.
	 */
	private boolean reglageDeConversion(Long societeId) {
		return reglages.findByClientSocieteIdAndRoleNom(societeId, ManagersService.ROLE_MANAGER_PARTENAIRE)
			.stream()
			.anyMatch(r -> !DROIT.equals(r.getDroit()));
	}

	/** Départ natif, comme V40 : réglage de ROLE_GESTIONNAIRE hors {@code demandes.*} (ancien client) et hors le droit géré. */
	private boolean departNatif(Long societeId) {
		return reglages.findByClientSocieteIdAndRoleNom(societeId, ManagersService.ROLE_MANAGER)
			.stream()
			.anyMatch(r -> !DROIT.equals(r.getDroit()) && !r.getDroit().startsWith("demandes."));
	}

	/**
	 * Vrai seulement si le droit est au plafond ET accordé au rôle qui porte les droits partenaire de la société (même
	 * choix de rôle que {@link #autoriser}) : un réglage sur ROLE_GESTIONNAIRE d'une société convertie ne compte pas.
	 */
	@Transactional(readOnly = true)
	boolean creationAutorisee(Long societeId) {
		if (societeId == null || !plafonds.existsByClientSocieteIdAndDroit(societeId, DROIT)) {
			return false;
		}
		return roleManager(societeId)
			.map(r -> reglages.findByClientSocieteIdAndRoleNom(societeId, r).stream().anyMatch(g -> DROIT.equals(g.getDroit())))
			.orElse(false);
	}

	private boolean membreAvecRole(Long societeId) {
		return jdbc.queryForObject("SELECT count(*) FROM appartenances a JOIN appartenances_roles ar "
				+ "ON ar.appartenance_id = a.id JOIN roles r ON r.id = ar.role_id WHERE a.societe_id = ? AND r.name = ?",
				Long.class, societeId, ManagersService.ROLE_MANAGER_PARTENAIRE) > 0;
	}

	private boolean membreAutreTenant(Long societeId) {
		return jdbc.queryForObject("SELECT count(*) FROM appartenances a JOIN societes_identites s ON s.id = a.societe_id "
				+ "WHERE a.societe_id = ? AND a.tenant_id IS DISTINCT FROM s.proprietaire_tenant_id", Long.class,
				societeId) > 0;
	}

}
