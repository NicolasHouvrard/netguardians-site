package com.logicielpourtous.site.features.clients;

import java.util.Locale;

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
 * Conversion d'une société cliente du principal en partenaire : la société existante reçoit la capacité PARTENAIRE, un
 * tenant (et son schéma) devient le sien, son contact existant est promu premier manager (ou, si l'adresse est
 * inconnue, un compte est créé comme pour tout nouveau partenaire). Aucune seconde société n'est créée et le lien de
 * client est conservé.
 *
 * <p>Tout se passe dans la transaction de l'appelant : une erreur annule tout, schéma compris. Tous les refus métier
 * sont tranchés avant la première écriture. L'autorisation de l'appelant est à sa charge. Ni e-mail ni raison sociale
 * ne sont journalisés.
 */
@Service
class ConversionClientEnPartenaireService {

	private static final int MAX = 255;

	private final SocieteIdentiteRepository registre;

	private final CapaciteSocieteRepository capacites;

	private final LienClientRepository liens;

	private final PartenaireReferentService referent;

	private final TenantManagementService tenants;

	private final PremierManagerService premierManager;

	private final ManagersService managers;

	private final AppartenanceRepository appartenances;

	private final EmailsUtilises emailsUtilises;

	private final CreationPartenaireService creation;

	ConversionClientEnPartenaireService(SocieteIdentiteRepository registre, CapaciteSocieteRepository capacites,
			LienClientRepository liens, PartenaireReferentService referent, TenantManagementService tenants,
			PremierManagerService premierManager, ManagersService managers, AppartenanceRepository appartenances,
			EmailsUtilises emailsUtilises, CreationPartenaireService creation) {
		this.registre = registre;
		this.capacites = capacites;
		this.liens = liens;
		this.referent = referent;
		this.tenants = tenants;
		this.premierManager = premierManager;
		this.managers = managers;
		this.appartenances = appartenances;
		this.emailsUtilises = emailsUtilises;
		this.creation = creation;
	}

	/**
	 * @param societeId société cliente à convertir ; @param email adresse du premier manager ; @param nom son nom ;
	 * @param raisonSociale nom du tenant créé
	 * @return l'identifiant de la société (inchangé)
	 * @throws IllegalStateException si la société n'est plus convertible ou si l'adresse est utilisée par un compte
	 *         étranger à la société (rien n'est écrit)
	 */
	@Transactional
	Long convertir(Long societeId, String email, String nom, String raisonSociale) {
		if (societeId == null) {
			throw new IllegalArgumentException("La société à convertir doit être renseignée.");
		}
		String mail = email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
		if (mail.length() < 3 || mail.length() > MAX || mail.indexOf('@') < 1 || mail.indexOf('@') == mail.length() - 1
				|| mail.chars().anyMatch(Character::isWhitespace)) {
			throw new IllegalArgumentException("L'adresse e-mail est invalide.");
		}
		String contact = nom == null ? "" : nom.strip();
		if (contact.isEmpty() || contact.length() > MAX) {
			throw new IllegalArgumentException("Le nom doit être renseigné.");
		}
		String raison = raisonSociale == null ? "" : raisonSociale.strip();
		if (raison.isEmpty() || raison.length() > MAX) {
			throw new IllegalArgumentException("La raison sociale doit être renseignée.");
		}

		// Tous les refus métier sont tranchés AVANT la première écriture.
		SocieteIdentite societe = registre.findById(societeId)
				.orElseThrow(() -> new IllegalStateException("La société à convertir n'existe plus."));
		if (capacites.existsBySocieteIdAndCapacite(societeId, TypeCapacite.PARTENAIRE)
				|| capacites.existsBySocieteIdAndCapacite(societeId, TypeCapacite.GLOBALE)) {
			throw new IllegalStateException("Cette société est déjà partenaire ou ne peut pas le devenir.");
		}
		Long principal = referent.partenaireDefaut();
		boolean clientDuPrincipal = liens.findByClientSocieteId(societeId)
				.map(l -> principal.equals(l.getPartenaireSocieteId())).orElse(false);
		if (!clientDuPrincipal) {
			throw new IllegalStateException("Cette société n'est plus cliente du partenaire principal de ce serveur.");
		}
		User existant = null;
		if (emailsUtilises.estUtilise(mail)) {
			// Seul un membre ACTIF de la société elle-même peut être promu : une adresse qui appartient à un compte
			// étranger à la société n'ouvre jamais l'accès à ce nouveau partenaire.
			existant = premierManager.trouverActif(mail).orElse(null);
			if (existant == null || appartenances.findByUserIdAndSocieteId(existant.getId(), societeId).isEmpty()) {
				throw new IllegalStateException(
						"Cette adresse e-mail est déjà utilisée par un compte qui n'appartient pas à la société.");
			}
		}

		Tenant tenant = tenants.creerTenantTransactionnel(raison, TenantManagementService.nouveauNomDeSchema());
		societe.setProprietaireTenantId(tenant.getId());
		registre.saveAndFlush(societe);
		creation.ajouterCapacitePartenaire(societeId);
		if (existant != null) {
			managers.promouvoirManager(existant.getId(), societeId);
		}
		else {
			User cree = premierManager.creer(mail, contact, tenant.getId());
			managers.ajouterUtilisateur(cree.getId(), societeId, java.util.Set.of(ManagersService.ROLE_MANAGER));
		}
		creation.initialiserDroitsEtEtat(societeId);
		return societeId;
	}

}
