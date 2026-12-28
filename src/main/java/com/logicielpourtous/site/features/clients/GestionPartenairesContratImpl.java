package com.logicielpourtous.site.features.clients;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.identite.SocieteIdentite;
import com.logicielpourtous.site.features.identite.SocieteIdentiteRepository;
import com.logicielpourtous.site.sdk.AnnuaireClientsContrat.CreationClient;
import com.logicielpourtous.site.sdk.AnnuaireClientsContrat.ResultatCreation;
import com.logicielpourtous.site.sdk.GestionPartenairesContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante;

/**
 * Gestion des partenaires, reservee a l'administrateur du serveur maitre. La garde est la PREMIERE instruction de
 * chaque methode et lit l'identite uniquement dans le bean {@link IdentiteContrat}, jamais dans un parametre.
 * <p>
 * Volontairement NON transactionnelle : la creation du partenaire s'execute dans sa propre transaction
 * (REQUIRES_NEW) et le journal est ecrit apres son retour. Si l'appelant annule ensuite sa propre transaction, le
 * partenaire reste cree (comportement documente et accepte).
 */
@Component
class GestionPartenairesContratImpl implements GestionPartenairesContrat {

	private static final String REFUS = "Réservé à l'administrateur du serveur maître.";

	private static final String CREE = "CREE";

	private final IdentiteContrat identite;

	private final CreationPartenaireService creation;

	private final JournalActionsMaitre journal;

	private final ModeleDroitsPartenaireService modele;

	private final AnnuaireClientsContratImpl annuaire;

	private final SocieteIdentiteRepository societes;

	private final CapaciteSocieteRepository capacites;

	private final TenantRepository tenants;

	private final EtatPartenaireRepository etats;

	private final LienClientRepository liens;

	private final AutorisationCreationPartenairesService autorisation;

	private final PlafondClientRepository plafonds;

	private final ReglageManagerRepository reglages;

	GestionPartenairesContratImpl(IdentiteContrat identite, CreationPartenaireService creation,
			JournalActionsMaitre journal, ModeleDroitsPartenaireService modele, AnnuaireClientsContratImpl annuaire,
			SocieteIdentiteRepository societes, CapaciteSocieteRepository capacites, TenantRepository tenants,
			EtatPartenaireRepository etats, LienClientRepository liens,
			AutorisationCreationPartenairesService autorisation, PlafondClientRepository plafonds,
			ReglageManagerRepository reglages) {
		this.autorisation = autorisation;
		this.plafonds = plafonds;
		this.reglages = reglages;
		this.identite = identite;
		this.creation = creation;
		this.journal = journal;
		this.modele = modele;
		this.annuaire = annuaire;
		this.societes = societes;
		this.capacites = capacites;
		this.tenants = tenants;
		this.etats = etats;
		this.liens = liens;
	}

	/** Echec ferme : toute anomalie de lecture de l'identite, ou toute identite incomplete, est un refus. */
	private IdentiteCourante adminDuMaitre() {
		IdentiteCourante moi;
		try {
			moi = identite.courante();
		}
		catch (RuntimeException e) {
			throw new SecurityException(REFUS);
		}
		if (moi == null || moi.userId() == null || moi.roles() == null || !moi.roles().contains("ROLE_ADMIN")
				|| !"MASTER".equals(moi.roleServeur())) {
			throw new SecurityException(REFUS);
		}
		return moi;
	}

	/**
	 * La ligne de journal est ecrite dans sa propre transaction validee, APRES le retour de la creation : (i) si la
	 * transaction de l'appelant annule ensuite ce qui a ete cree, la ligne de journal reste ; (ii) si l'ecriture du
	 * journal echoue apres une creation validee, l'appelant recoit une exception alors que la creation reste validee (un
	 * nouvel essai repondrait SIREN_DEJA_CONNU).
	 */
	@Override
	public ResultatPartenaire creerPartenaire(CreationPartenaire demande) {
		IdentiteCourante admin = adminDuMaitre();
		ResultatPartenaire r = creation.creer(demande);
		if (CREE.equals(r.issue())) {
			journal.enregistrer(admin.userId(), JournalActionsMaitre.PARTENAIRE_CREE, r.societeId(), r.societeId());
		}
		return r;
	}

	/** Meme semantique de journal que {@link #creerPartenaire} : ecrit apres coup, dans sa propre transaction. */
	@Override
	public ResultatCreation creerClientPourPartenaire(CreationClient demande) {
		IdentiteCourante admin = adminDuMaitre();
		if (demande == null) {
			throw new IllegalArgumentException("La demande doit être renseignée.");
		}
		Long cible = demande.partenaireSocieteId();
		if (cible == null) {
			throw new IllegalArgumentException("La société partenaire doit être renseignée.");
		}
		SocieteIdentite partenaire = societes.findById(cible)
			.filter(s -> capacites.existsBySocieteIdAndCapacite(s.getId(), TypeCapacite.PARTENAIRE))
			.orElseThrow(() -> new IllegalArgumentException("Société partenaire inconnue ou sans capacité partenaire."));
		Long tenant = partenaire.getProprietaireTenantId();
		if (tenant == null || tenants.findById(tenant).isEmpty()) {
			throw new IllegalArgumentException("La société partenaire n'a pas de tenant propriétaire valide.");
		}
		ResultatCreation r = annuaire.creerClientPour(cible, demande);
		if (CREE.equals(r.issue())) {
			journal.enregistrer(admin.userId(), JournalActionsMaitre.CLIENT_CREE_POUR_PARTENAIRE, cible, r.societeId());
		}
		return r;
	}

	@Override
	public List<PartenaireResume> listerPartenaires() {
		adminDuMaitre();
		Set<Long> ids = capacites.findByCapacite(TypeCapacite.PARTENAIRE)
			.stream()
			.map(CapaciteSociete::getSocieteId)
			.collect(Collectors.toSet());
		if (ids.isEmpty()) {
			return List.of();
		}
		Map<Long, EtatPartenaire> etatParId = etats.findAllById(ids)
			.stream()
			.collect(Collectors.toMap(EtatPartenaire::getSocieteId, Function.identity()));
		List<SocieteIdentite> liste = societes.findAllById(ids);
		Set<Long> tenantIds = liste.stream()
			.map(SocieteIdentite::getProprietaireTenantId)
			.filter(java.util.Objects::nonNull)
			.collect(Collectors.toSet());
		Map<Long, Tenant> tenantParId = tenants.findAllById(tenantIds)
			.stream()
			.collect(Collectors.toMap(Tenant::getId, Function.identity()));
		String droitCreer = ActivationRacineService.DROIT_CREER_PARTENAIRES;
		Set<Long> auPlafond = plafonds.findByDroit(droitCreer)
			.stream()
			.map(PlafondClient::getClientSocieteId)
			.collect(Collectors.toSet());
		Set<Long> auRole = reglages.findByDroit(droitCreer)
			.stream()
			.filter(r -> ManagersService.ROLE_MANAGER.equals(r.getRoleNom())
					|| ManagersService.ROLE_MANAGER_PARTENAIRE.equals(r.getRoleNom()))
			.map(ReglageManager::getClientSocieteId)
			.collect(Collectors.toSet());
		return liste.stream().map(s -> {
			Tenant t = s.getProprietaireTenantId() == null ? null : tenantParId.get(s.getProprietaireTenantId());
			EtatPartenaire etat = etatParId.get(s.getId());
			return new PartenaireResume(s.getId(), s.getSiren(), t == null ? null : t.getName(),
					etat == null ? "ACTIF" : etat.getEtat(),
					auPlafond.contains(s.getId()) && auRole.contains(s.getId()));
		}).toList();
	}

	/** Garde admin en premier ; partenaire inconnu ou sans capacite PARTENAIRE : IllegalArgumentException. */
	@Override
	@Transactional(readOnly = true)
	public List<ClientResume> listerClientsDuPartenaire(long partenaireSocieteId) {
		adminDuMaitre();
		societes.findById(partenaireSocieteId)
			.filter(s -> capacites.existsBySocieteIdAndCapacite(s.getId(), TypeCapacite.PARTENAIRE))
			.orElseThrow(() -> new IllegalArgumentException("Société partenaire inconnue ou sans capacité partenaire."));
		Map<Long, Instant> depuis = liens.findByPartenaireSocieteId(partenaireSocieteId)
			.stream()
			.collect(Collectors.toMap(LienClient::getClientSocieteId, LienClient::getDepuis));
		return annuaire.clientsDuPartenaire(partenaireSocieteId)
			.stream()
			.map(c -> new ClientResume(c.societeId(), c.siren(), c.nom(), depuis.get(c.societeId()), c.origine()))
			.sorted(Comparator.comparing(ClientResume::depuis, Comparator.nullsLast(Comparator.reverseOrder())))
			.toList();
	}

	/** Garde ADMIN du Maître en premier ; le journal est écrit après coup, seulement si quelque chose a changé. */
	@Override
	public void autoriserCreationPartenaires(Long partenaireSocieteId, boolean autoriser) {
		IdentiteCourante admin = adminDuMaitre();
		if (autorisation.autoriser(partenaireSocieteId, autoriser)) {
			journal.enregistrer(admin.userId(), autoriser ? JournalActionsMaitre.CREATION_PARTENAIRES_ACCORDEE
					: JournalActionsMaitre.CREATION_PARTENAIRES_RETIREE, partenaireSocieteId, partenaireSocieteId);
		}
	}

	@Override
	public Set<String> modeleDroits() {
		adminDuMaitre();
		return modele.droits();
	}

	@Override
	public void remplacerModeleDroits(Set<String> droits) {
		IdentiteCourante admin = adminDuMaitre();
		modele.remplacer(droits);
		journal.enregistrer(admin.userId(), JournalActionsMaitre.MODELE_DROITS_MODIFIE, null, null);
	}

}
