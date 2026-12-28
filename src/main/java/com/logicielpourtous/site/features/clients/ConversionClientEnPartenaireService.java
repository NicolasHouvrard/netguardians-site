package com.logicielpourtous.site.features.clients;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantManagementService;
import com.logicielpourtous.site.features.identite.EmailsUtilises;
import com.logicielpourtous.site.features.identite.SocieteIdentite;
import com.logicielpourtous.site.features.identite.SocieteIdentiteRepository;
import com.logicielpourtous.site.features.user.AppartenanceRepository;
import com.logicielpourtous.site.features.user.User;

/**
 * Conversion d'une société cliente d'un partenaire (son référent, principal ou non) en partenaire : la société existante reçoit la capacité PARTENAIRE et
 * un tenant (et son schéma) devient le sien. La société reste cliente du principal (capacité CLIENT, lien, plafond et
 * droits de client conservés) et ses membres gardent leur espace client : seul le contact désigné reçoit, EN PLUS de
 * son appartenance cliente, une seconde appartenance (même société, tenant du partenaire, rôles manager et manager
 * partenaire). Si l'adresse est inconnue, un compte n'est créé que pour une conversion sur demande du client
 * ({@code convertirSurDemandeDuClient}) ; la conversion décidée par le partenaire exige un membre existant et actif. Les droits de départ
 * du partenaire sont le modèle des partenaires LIMITÉ au plafond du référent (jamais plus que le parent) et sans
 * {@code partenaires.creer} ; ils s'ajoutent au plafond sans le remplacer et ne vont qu'au rôle manager partenaire, donc
 * au seul désigné. Les droits omis sont journalisés (sans texte utilisateur).
 *
 * <p>Tout se passe dans la transaction de l'appelant : une erreur annule tout, schéma compris. Tous les refus métier
 * sont tranchés avant la première écriture. L'autorisation de l'appelant est à sa charge. Ni e-mail ni raison sociale
 * ne sont journalisés.
 */
@Service
class ConversionClientEnPartenaireService {

	private static final Logger LOG = LoggerFactory.getLogger(ConversionClientEnPartenaireService.class);

	private static final int MAX = 255;

	private final SocieteIdentiteRepository registre;

	private final CapaciteSocieteRepository capacites;

	private final LienClientRepository liens;

	private final TenantManagementService tenants;

	private final PremierManagerService premierManager;

	private final ManagersService managers;

	private final AppartenanceRepository appartenances;

	private final EmailsUtilises emailsUtilises;

	private final CreationPartenaireService creation;

	private final DroitsService droits;

	private final ModeleDroitsPartenaireService modele;

	private final PlafondClientRepository plafonds;

	private final JdbcTemplate jdbc;

	ConversionClientEnPartenaireService(SocieteIdentiteRepository registre, CapaciteSocieteRepository capacites,
			LienClientRepository liens, TenantManagementService tenants,
			PremierManagerService premierManager, ManagersService managers, AppartenanceRepository appartenances,
			EmailsUtilises emailsUtilises, CreationPartenaireService creation, DroitsService droits,
			ModeleDroitsPartenaireService modele, PlafondClientRepository plafonds, JdbcTemplate jdbc) {
		this.registre = registre;
		this.capacites = capacites;
		this.liens = liens;
		this.tenants = tenants;
		this.premierManager = premierManager;
		this.managers = managers;
		this.appartenances = appartenances;
		this.emailsUtilises = emailsUtilises;
		this.creation = creation;
		this.droits = droits;
		this.modele = modele;
		this.plafonds = plafonds;
		this.jdbc = jdbc;
	}

	/**
	 * @param societeId société cliente à convertir ; @param partenaireAppelantId son partenaire référent attendu
	 *        (lien de client DIRECT exigé) ; @param email adresse du premier manager ; @param nom son nom ;
	 * @param raisonSociale nom du tenant créé
	 * @return l'identifiant de la société (inchangé)
	 * @throws IllegalStateException si la société n'est plus convertible ou si l'adresse est utilisée par un compte
	 *         étranger à la société (rien n'est écrit)
	 */
	@Transactional
	Long convertirSurDemandeDuClient(Long societeId, Long partenaireAppelantId, String email, String nom,
			String raisonSociale) {
		return convertir(societeId, partenaireAppelantId, email, nom, raisonSociale, ModeContact.DEMANDE_DU_CLIENT);
	}

	/**
	 * Conversion décidée par le partenaire : le contact désigné doit être un compte existant, actif et déjà membre de la
	 * société du client. Adresse inconnue, compte inactif ou membre d'une autre société : même refus, avant toute écriture ;
	 * aucun compte n'est créé et aucun nom n'est utilisé.
	 */
	@Transactional
	Long convertirAvecMembreExistant(Long societeId, Long partenaireAppelantId, String email, String raisonSociale) {
		return convertir(societeId, partenaireAppelantId, email, null, raisonSociale, ModeContact.MEMBRE_EXISTANT);
	}

	/** Provenance du contact désigné : le mode est toujours explicite, il n'y a pas de valeur par défaut. */
	private enum ModeContact {
		/** Le client lui-même a demandé le partenariat : l'adresse peut être nouvelle (compte créé). */
		DEMANDE_DU_CLIENT,
		/** Le partenaire décide : seul un membre existant et actif de la société du client est admis. */
		MEMBRE_EXISTANT
	}

	private Long convertir(Long societeId, Long partenaireAppelantId, String email, String nom, String raisonSociale,
			ModeContact mode) {
		boolean membreExistantSeulement = mode == ModeContact.MEMBRE_EXISTANT;
		if (societeId == null) {
			throw new IllegalArgumentException("La société à convertir doit être renseignée.");
		}
		if (partenaireAppelantId == null) {
			throw new IllegalArgumentException("Le partenaire appelant doit être renseigné.");
		}
		String mail = email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
		if (mail.length() < 3 || mail.length() > MAX || mail.indexOf('@') < 1 || mail.indexOf('@') == mail.length() - 1
				|| mail.chars().anyMatch(Character::isWhitespace)) {
			throw new IllegalArgumentException("L'adresse e-mail est invalide.");
		}
		String contact = nom == null ? "" : nom.strip();
		if (!membreExistantSeulement && (contact.isEmpty() || contact.length() > MAX)) {
			throw new IllegalArgumentException("Le nom doit être renseigné.");
		}
		String raison = raisonSociale == null ? "" : raisonSociale.strip();
		if (raison.isEmpty() || raison.length() > MAX) {
			throw new IllegalArgumentException("La raison sociale doit être renseignée.");
		}

		// Tous les refus métier sont tranchés AVANT la première écriture.
		// Verrou de la ligne de la société : un changement de partenaire concurrent attend la fin de la conversion.
		List<Long> verrou = jdbc.queryForList("SELECT id FROM societes_identites WHERE id = ? FOR UPDATE", Long.class,
				societeId);
		SocieteIdentite societe = verrou.isEmpty() ? null : registre.findById(societeId).orElse(null);
		if (societe == null) {
			throw new IllegalStateException("La société à convertir n'existe plus.");
		}
		if (capacites.existsBySocieteIdAndCapacite(societeId, TypeCapacite.PARTENAIRE)
				|| capacites.existsBySocieteIdAndCapacite(societeId, TypeCapacite.GLOBALE)) {
			throw new IllegalStateException("Cette société est déjà partenaire ou ne peut pas le devenir.");
		}
		boolean clientDuReferent = liens.findByClientSocieteId(societeId)
				.map(l -> partenaireAppelantId.equals(l.getPartenaireSocieteId())).orElse(false);
		if (!clientDuReferent || !capacites.existsBySocieteIdAndCapacite(societeId, TypeCapacite.CLIENT)
				|| !capacites.existsBySocieteIdAndCapacite(partenaireAppelantId, TypeCapacite.PARTENAIRE)) {
			throw new IllegalStateException("Cette société n'est plus cliente du partenaire appelant.");
		}
		User existant = null;
		if (membreExistantSeulement || emailsUtilises.estUtilise(mail)) {
			// Seul un membre ACTIF de la société elle-même peut être promu : une adresse qui appartient à un compte
			// étranger à la société n'ouvre jamais l'accès à ce nouveau partenaire.
			existant = premierManager.trouverActif(mail).orElse(null);
			if (existant == null || appartenances.findByUserIdAndSocieteId(existant.getId(), societeId).isEmpty()) {
				throw new IllegalStateException(membreExistantSeulement
						? "Le contact désigné n'est pas un membre actif de la société."
						: "Cette adresse e-mail est déjà utilisée par un compte qui n'appartient pas à la société.");
			}
		}

		Tenant tenant = tenants.creerTenantTransactionnel(raison, TenantManagementService.nouveauNomDeSchema());
		societe.setProprietaireTenantId(tenant.getId());
		registre.saveAndFlush(societe);
		creation.ajouterCapacitePartenaire(societeId);
		User manager = existant != null ? existant : premierManager.creer(mail, contact, tenant.getId());
		managers.ajouterAppartenancePartenaire(manager.getId(), societeId);
		// Le fils n'a jamais plus que son parent : modèle ∩ plafond du parent, sans partenaires.creer.
		Set<String> plafondParent = plafonds.findByClientSocieteId(partenaireAppelantId).stream()
				.map(PlafondClient::getDroit).collect(Collectors.toSet());
		Set<String> depart = new TreeSet<>();
		Set<String> omis = new TreeSet<>();
		for (String d : modele.droits()) {
			if (ActivationRacineService.DROIT_CREER_PARTENAIRES.equals(d)) {
				continue;
			}
			(plafondParent.contains(d) ? depart : omis).add(d);
		}
		if (!omis.isEmpty()) {
			LOG.info("Conversion de la société {} : droits de départ omis car absents du plafond du partenaire {} : {}",
					societeId, partenaireAppelantId, omis);
		}
		droits.ajouterAuPlafond(societeId, depart);
		droits.accorderAuRole(societeId, ManagersService.ROLE_MANAGER_PARTENAIRE, depart);
		creation.initialiserEtat(societeId);
		return societeId;
	}

}
