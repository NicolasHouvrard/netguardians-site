package com.logicielpourtous.site.plugins.demandes;

import com.logicielpourtous.site.plugins.demandes.GardeAcces.Client;
import com.logicielpourtous.site.plugins.demandes.GardeAcces.Partenaire;
import com.logicielpourtous.site.sdk.PartenairePrincipalContrat;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Règles métier des demandes. Aucune méthode ne reçoit ni société ni utilisateur : tout vient de l'identité courante,
 * via {@link GardeAcces} (droit PUIS rattachement, avant toute lecture ou écriture). Une demande se charge toujours par
 * {@code findByIdAndPartenaireSocieteId...} AVANT ses messages ; « inconnue », « d'un autre partenaire » et « d'un autre
 * client » donnent la même {@link Introuvable}. Il n'existe aucune suppression : on annule ({@code ANNULEE}).
 *
 * <p>Les valeurs retournées sont des {@code record} de lecture, jamais des entités JPA : les gabarits ne peuvent donc pas
 * atteindre un message privé ni un champ interne par accident. Les types côté client ({@link DemandeClientVue},
 * {@link MessageClientVue}, {@link DetailClient}) ne portent ni visibilité, ni auteur interne, ni coordonnées.</p>
 *
 * <p>Règle des droits partenaire (sur la société de l'identité) : {@code demandes.lire} = lecture (liste, détail
 * public, comptages) + message PUBLIC ; {@code demandes.creer} = création ; {@code demandes.traiter} = actions
 * (statut, priorité, type, rattachement, prise en charge) + notes PRIVEES + lecture des notes internes. Les droits sont
 * indépendants : un traitant sans {@code lire} peut agir (par identifiant) mais ne peut pas lire le détail ni la liste. La
 * migration du cœur accorde les trois ensemble ; exiger {@code lire} pour traiter serait une ligne dans
 * {@code GardeAcces.partenaire}, non faite car non demandée. Côté client : {@code demandes.client} seul, par les méthodes
 * {@code ...Client} (jamais de visibilité choisie par le client).</p>
 *
 * <p>Limites connues : le plafond de 500 messages se vérifie avant l'écriture sans verrou (deux réponses simultanées
 * pourraient le dépasser de peu) ; les messages système (journal d'audit) ne comptent pas dans les 500 mais un plafond dur
 * de 2000 messages arrête le journal  ; chaque message touche et enregistre la demande avant d'être écrit (verrou optimiste), donc un
 * message concurrent à une annulation est refusé (« réessayez ») au lieu d'arriver sur une demande annulée.</p>
 */
@Service
public class DemandeService {

	private static final java.util.logging.Logger JOURNAL = java.util.logging.Logger
		.getLogger(DemandeService.class.getName());

	static final int TITRE_MAX = 200;

	static final int DESCRIPTION_MAX = 10_000;

	static final int MESSAGE_MAX = 5_000;

	/** Borne du message saisi sur le formulaire public (anonyme) : plus stricte que la description d'un partenaire. */
	static final int MESSAGE_WEB_MAX = 5_000;

	static final int MESSAGES_MAX = 500;

	/** Plafond dur, journal système compris : au-delà le journal n'écrit plus. */
	static final int MESSAGES_TOTAL_MAX = 2000;

	static final int NOM_MAX = 200;

	static final int EMAIL_MAX = 254;

	static final int TELEPHONE_MAX = 40;

	static final int TEXTE_RECHERCHE_MAX = 100;

	static final int TAILLE_MAX = 50;

	static final int TAILLE_DEFAUT = 20;

	private static final int PAGE_MAX = 10_000;

	private static final Pattern EMAIL = Pattern.compile("^[A-Za-z0-9._%+-]{1,64}@[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)+$");

	private static final Pattern TELEPHONE = Pattern.compile("^[0-9+().\\- ]{3,40}$");

	private static final Set<StatutDemande> EN_COURS = EnumSet.of(StatutDemande.NOUVELLE, StatutDemande.EN_COURS);

	private static final Set<String> TYPES = EnumSet.allOf(TypeDemande.class)
		.stream()
		.map(Enum::name)
		.collect(java.util.stream.Collectors.toUnmodifiableSet());

	private final GardeAcces garde;

	private final DemandeRepository demandes;

	private final MessageRepository messages;

	private final ReferenceDemande references;

	private final LimiteurCreations limiteur;

	private final PartenairePrincipalContrat principal;

	public DemandeService(GardeAcces garde, DemandeRepository demandes, MessageRepository messages,
			ReferenceDemande references, LimiteurCreations limiteur, PartenairePrincipalContrat principal) {
		this.garde = garde;
		this.demandes = demandes;
		this.messages = messages;
		this.references = references;
		this.limiteur = limiteur;
		this.principal = principal;
	}

	// ---- saisies

	/** Saisie du partenaire (téléphone ou courriel) ; le client est facultatif. */
	public record CreationPartenaire(Long clientSocieteId, String demandeurNom, String demandeurEmail,
			String demandeurTelephone, String type, String titre, String description, CanalDemande canal,
			PrioriteDemande priorite) {
	}

	/** Saisie d'un client depuis son espace. */
	public record CreationClient(String type, String titre, String description) {
	}

	/** Saisie du formulaire public (aucune identité). */
	public record CreationWeb(String nom, String email, String telephone, String type, String titre,
			String message) {
	}

	/** Filtres de la liste partenaire ; {@code clientSocieteId} est vérifié par rattachement. */
	public record FiltreListe(StatutDemande statut, boolean moi, Long clientSocieteId, String texte, int page,
			int taille) {

		public static FiltreListe tout() {
			return new FiltreListe(null, false, null, null, 0, TAILLE_DEFAUT);
		}

	}

	// ---- vues de lecture

	/** Vue partenaire d'une demande (jamais l'entité JPA). */
	public record DemandeVue(Long id, String reference, Long clientSocieteId, String demandeurNom,
			String demandeurEmail, String demandeurTelephone, String titre, String description, String type,
			CanalDemande canal, PrioriteDemande priorite, StatutDemande statut, Long creeParUserId,
			Long assigneUserId, Instant creeLe, Instant majLe) {
	}

	/** Vue client d'une demande : ni partenaire, ni assigné, ni coordonnées, ni priorité interne. */
	public record DemandeClientVue(Long id, String reference, String titre, String description, String type,
			StatutDemande statut, Instant creeLe, Instant majLe) {
	}

	/** Message vu par le partenaire (visibilité et auteur compris). */
	public record MessageVue(Long id, VisibiliteMessage visibilite, Long auteurUserId, String auteurNom,
			String contenu, Instant creeLe) {
	}

	/** Message vu par le client : toujours public ; {@code moi} vaut vrai pour ses propres messages. */
	public record MessageClientVue(Long id, String auteurNom, String contenu, Instant creeLe, boolean moi) {
	}

	/** {@code peutTraiter} : le détail contient les notes internes et les actions de traitement sont permises. */
	public record DetailPartenaire(DemandeVue demande, List<MessageVue> messages, boolean peutTraiter) {
	}

	public record DetailClient(DemandeClientVue demande, List<MessageClientVue> messages) {
	}

	/** Client proposé dans une liste de choix : identifiant et nom (nul si l'annuaire n'en donne pas). */
	public record ClientPropose(Long societeId, String nom) {
	}

	public record PageResultat<T>(List<T> elements, int page, int taille, long total) {
	}

	// ---- clients proposés

	/**
	 * Clients du partenaire courant pour les listes de choix (filtre, création, rattachement) : réservés à qui a le droit
	 * {@code clients.lire} (comme la liste du plugin clients) ou {@code demandes.traiter} (choix de rattachement) ; sinon,
	 * sans identité ou si l'annuaire refuse : liste vide (l'écran n'affiche alors que « Société n° X »).
	 */
	@Transactional(readOnly = true)
	public List<ClientPropose> clientsProposes() {
		Optional<Partenaire> p;
		try {
			p = garde.partenaireAvecUnDroit(GardeAcces.CLIENTS_LIRE, GardeAcces.TRAITER);
		}
		catch (AccesRefuse e) {
			return List.of();
		}
		if (p.isEmpty()) {
			return List.of();
		}
		return garde.clientsDuPartenaire(p.get())
			.stream()
			.map(c -> new ClientPropose(c.societeId(), c.nom()))
			.toList();
	}

	// ---- création

	/**
	 * Contrôle seul du droit de création (écran de saisie du partenaire) : {@link AccesRefuse} sans le droit
	 * {@code demandes.creer} ou sans identité. N'ouvre aucun dépôt ; la création re-contrôle le droit elle-même.
	 */
	public void exigerDroitCreation() {
		garde.partenaire(GardeAcces.CREER);
	}

	/**
	 * Contrôle seul du droit client (écran de saisie du client) : {@link AccesRefuse} sans identité de client rattaché à
	 * un partenaire. N'ouvre aucun dépôt ; chaque lecture ou écriture re-contrôle le droit elle-même.
	 */
	public void exigerDroitClient() {
		garde.client();
	}

	@Transactional
	public DemandeVue creerParPartenaire(CreationPartenaire saisie) {
		return creerParPartenaire(saisie, false);
	}

	/**
	 * Création du partenaire ; {@code viaContrat} marque l'entrée du journal (texte fixe) quand la demande vient d'un
	 * autre plugin par {@code DemandesContrat}, pour la distinguer d'une saisie manuelle.
	 */
	@Transactional
	public DemandeVue creerParPartenaire(CreationPartenaire saisie, boolean viaContrat) {
		Partenaire p = garde.partenaire(GardeAcces.CREER);
		Long client = null;
		if (saisie != null && saisie.clientSocieteId() != null) {
			client = garde.clientRattache(p, saisie.clientSocieteId());
		}
		if (saisie == null) {
			throw new DonneeInvalide("Saisie invalide.");
		}
		if (saisie.canal() != CanalDemande.TELEPHONE && saisie.canal() != CanalDemande.COURRIEL) {
			throw new DonneeInvalide("Canal invalide : téléphone ou courriel.");
		}
		String type = type(saisie.type());
		String titre = titre(saisie.titre());
		String description = texte(saisie.description(), DESCRIPTION_MAX, "Description");
		String nom = nom(saisie.demandeurNom(), false);
		String email = email(saisie.demandeurEmail(), false);
		String telephone = telephone(saisie.demandeurTelephone());
		PrioriteDemande priorite = saisie.priorite() == null ? PrioriteDemande.NORMALE : saisie.priorite();
		compter(p.userId());
		Demande d = new Demande(references.suivante(), p.societeId(), titre, description, saisie.canal());
		d.setClientSocieteId(client);
		d.setDemandeurNom(nom);
		d.setDemandeurEmail(email);
		d.setDemandeurTelephone(telephone);
		d.setType(type);
		d.setPriorite(priorite);
		d.setCreeParUserId(p.userId());
		Demande sauvee = demandes.save(d);
		journal(sauvee.getId(), p.userId(), "Demande créée (canal " + saisie.canal() + ")"
				+ (viaContrat ? " via contrat." : "."));
		return vue(sauvee);
	}

	@Transactional
	public DemandeClientVue creerParClient(CreationClient saisie) {
		Client c = garde.client();
		if (saisie == null) {
			throw new DonneeInvalide("Saisie invalide.");
		}
		String type = type(saisie.type());
		String titre = titre(saisie.titre());
		String description = texte(saisie.description(), DESCRIPTION_MAX, "Description");
		compter(c.userId());
		Demande d = new Demande(references.suivante(), c.partenaireSocieteId(), titre, description,
				CanalDemande.ESPACE_CLIENT);
		d.setClientSocieteId(c.societeId());
		d.setType(type);
		d.setCreeParUserId(c.userId());
		Demande sauvee = demandes.save(d);
		journal(sauvee.getId(), c.userId(), "Demande créée depuis l'espace client.");
		return vueClient(sauvee);
	}

	/**
	 * Création depuis le formulaire public : AUCUNE identité n'est lue. Partenaire = partenaire principal du serveur ;
	 * absent, bloqué ou en erreur : {@link ServiceIndisponible}, sans aucune écriture. Retourne la référence.
	 */
	@Transactional
	public String creerDepuisWeb(CreationWeb saisie) {
		if (saisie == null) {
			throw new DonneeInvalide("Saisie invalide.");
		}
		String nom = nom(saisie.nom(), true);
		String email = email(saisie.email(), true);
		String telephone = telephone(saisie.telephone());
		String type = type(saisie.type());
		String titre = titre(saisie.titre());
		String message = texte(saisie.message(), MESSAGE_WEB_MAX, "Message");
		Long partenaire = partenairePrincipal();
		Demande d = new Demande(references.suivante(), partenaire, titre, message, CanalDemande.SITE_WEB);
		d.setDemandeurNom(nom);
		d.setDemandeurEmail(email);
		d.setDemandeurTelephone(telephone);
		d.setType(type);
		Demande sauvee = demandes.save(d);
		journal(sauvee.getId(), null, "Demande reçue par le formulaire du site.");
		return sauvee.getReference();
	}

	private Long partenairePrincipal() {
		Optional<Long> societe;
		try {
			societe = principal.societeId();
		}
		catch (RuntimeException e) {
			throw new ServiceIndisponible();
		}
		if (societe == null || societe.isEmpty() || societe.get() == null || societe.get() <= 0) {
			throw new ServiceIndisponible();
		}
		return societe.get();
	}

	// ---- traitement (droit demandes.traiter)

	@Transactional
	public DemandeVue changerStatut(Long id, StatutDemande statut) {
		Partenaire p = garde.partenaire(GardeAcces.TRAITER);
		if (statut == null) {
			throw new DonneeInvalide("Statut invalide.");
		}
		Demande d = charger(p, id);
		if (d.getStatut() != statut) {
			StatutDemande ancien = d.getStatut();
			d.setStatut(statut);
			enregistrer(d);
			journal(d.getId(), p.userId(), "Statut : " + ancien + " → " + statut + ".");
		}
		return vue(d);
	}

	@Transactional
	public DemandeVue changerPriorite(Long id, PrioriteDemande priorite) {
		Partenaire p = garde.partenaire(GardeAcces.TRAITER);
		if (priorite == null) {
			throw new DonneeInvalide("Priorité invalide.");
		}
		Demande d = charger(p, id);
		if (d.getPriorite() == priorite) {
			return vue(d); // aucun changement : ni écriture ni journal
		}
		d.setPriorite(priorite);
		enregistrer(d);
		return vue(d);
	}

	@Transactional
	public DemandeVue changerType(Long id, String type) {
		Partenaire p = garde.partenaire(GardeAcces.TRAITER);
		if (type == null) {
			throw new DonneeInvalide("Type invalide.");
		}
		String valeur = type(type);
		Demande d = charger(p, id);
		if (valeur.equals(d.getType())) {
			return vue(d);
		}
		d.setType(valeur);
		enregistrer(d);
		return vue(d);
	}

	@Transactional
	public DemandeVue rattacherClient(Long id, Long clientSocieteId) {
		Partenaire p = garde.partenaire(GardeAcces.TRAITER);
		long client = garde.clientRattache(p, clientSocieteId);
		Demande d = charger(p, id);
		if (Long.valueOf(client).equals(d.getClientSocieteId())) {
			return vue(d); // déjà rattachée à ce client (le rattachement a été vérifié ci-dessus)
		}
		d.setClientSocieteId(client);
		enregistrer(d);
		journal(d.getId(), p.userId(), "Rattachée au client (société n° " + client + ").");
		return vue(d);
	}

	@Transactional
	public DemandeVue sePrendreEnCharge(Long id) {
		Partenaire p = garde.partenaire(GardeAcces.TRAITER);
		Demande d = charger(p, id);
		if (d.getAssigneUserId() != null && d.getAssigneUserId() == p.userId()) {
			return vue(d);
		}
		d.setAssigneUserId(p.userId());
		enregistrer(d);
		journal(d.getId(), p.userId(), "Prise en charge par l'utilisateur n° " + p.userId() + ".");
		return vue(d);
	}

	/** Libère SA propre prise en charge ; la demande d'un autre n'est pas libérable (il faut la reprendre). */
	@Transactional
	public DemandeVue seLiberer(Long id) {
		Partenaire p = garde.partenaire(GardeAcces.TRAITER);
		Demande d = charger(p, id);
		if (d.getAssigneUserId() == null) {
			return vue(d); // personne n'est assigné : rien à libérer
		}
		if (d.getAssigneUserId() != p.userId()) {
			throw new DonneeInvalide("Cette demande n'est pas prise en charge par vous.");
		}
		d.setAssigneUserId(null);
		enregistrer(d);
		journal(d.getId(), p.userId(), "Libérée par l'utilisateur n° " + p.userId() + ".");
		return vue(d);
	}

	// ---- discussion

	/**
	 * Message du PARTENAIRE : public avec {@code demandes.lire} (ou traiter), privé avec {@code demandes.traiter}
	 * seulement. N'utilise QUE le chemin partenaire (société de l'identité = partenaire propriétaire) : un utilisateur
	 * qui est aussi client d'un autre partenaire répond en client par {@link #ajouterMessageClient}.
	 */
	@Transactional
	public void ajouterMessagePartenaire(Long demandeId, VisibiliteMessage visibilite, String contenu) {
		Partenaire p = garde.partenaireAvecUnDroit(GardeAcces.LIRE, GardeAcces.TRAITER).orElseThrow(AccesRefuse::new);
		if (visibilite == null) {
			throw new DonneeInvalide("Visibilité invalide.");
		}
		if (visibilite == VisibiliteMessage.PRIVE) {
			garde.partenaire(GardeAcces.TRAITER);
		}
		String texte = texte(contenu, MESSAGE_MAX, "Message");
		Demande d = charger(p, demandeId);
		if (visibilite == VisibiliteMessage.PUBLIC && d.getClientSocieteId() == null) {
			// Décision 5 : sans client il n'y a personne à qui répondre ; seule une note interne est possible.
			throw new DonneeInvalide("Cette demande n'a pas de client : seule une note interne est possible.");
		}
		ecrire(d, visibilite, texte, p.userId(), Message.AUTEUR_PARTENAIRE, false);
	}

	/**
	 * Réponse du CLIENT propriétaire : toujours publique (aucun paramètre de visibilité : un client ne peut pas écrire
	 * en privé par construction). Une réponse sur une demande terminée la remet en cours.
	 */
	@Transactional
	public void ajouterMessageClient(Long demandeId, String contenu) {
		Client c = garde.client();
		String texte = texte(contenu, MESSAGE_MAX, "Message");
		ecrire(chargerClient(c, demandeId), VisibiliteMessage.PUBLIC, texte, c.userId(), Message.AUTEUR_CLIENT, true);
	}

	private void ecrire(Demande d, VisibiliteMessage visibilite, String texte, long auteur, String auteurNom,
			boolean parLeClient) {
		if (d.getStatut() == StatutDemande.ANNULEE) {
			throw new DonneeInvalide("Cette demande est annulée : aucun message ne peut y être ajouté.");
		}
		// Comptages par requête (aucun message chargé, aucune lecture de contenu privé) : 500 messages de discussion
		// (journal système exclu) et plafond dur de 2000 messages au total.
		if (messages.compterMessagesHorsJournal(d.getId()) >= MESSAGES_MAX
				|| messages.compterMessagesDeLaDemande(d.getId()) >= MESSAGES_TOTAL_MAX) {
			throw new DonneeInvalide("Cette demande a atteint le nombre maximal de messages.");
		}
		// Atomicité : la demande est touchée et vidée AVANT l'insertion du message, donc une annulation (ou un autre
		// message) validée entre-temps fait échouer cette écriture (« réessayez ») au lieu de laisser un message orphelin.
		boolean rouvre = parLeClient && d.getStatut() == StatutDemande.TERMINEE;
		if (rouvre) {
			d.setStatut(StatutDemande.EN_COURS);
		}
		d.marquerActivite();
		enregistrer(d);
		Message m = new Message(d.getId(), visibilite, texte);
		m.setAuteurUserId(auteur);
		m.setAuteurNom(auteurNom);
		messages.save(m);
		if (rouvre) {
			journal(d.getId(), auteur, "Statut : " + StatutDemande.TERMINEE + " → " + StatutDemande.EN_COURS
					+ " (réponse du client).");
		}
	}

	// ---- lectures

	@Transactional(readOnly = true)
	public PageResultat<DemandeVue> lister(FiltreListe filtre) {
		Partenaire p = garde.partenaire(GardeAcces.LIRE);
		FiltreListe f = filtre == null ? FiltreListe.tout() : filtre;
		long client = f.clientSocieteId() == null ? 0L : garde.clientRattache(p, f.clientSocieteId());
		String motif = motif(f.texte());
		Set<StatutDemande> statuts = f.statut() == null ? EnumSet.allOf(StatutDemande.class)
				: EnumSet.of(f.statut());
		long assigne = f.moi() ? p.userId() : 0L;
		Page<Demande> page = demandes.rechercherPourPartenaireSocieteId(p.societeId(), statuts, assigne, client, motif,
				pagination(f.page(), f.taille()));
		return new PageResultat<>(page.getContent().stream().map(DemandeService::vue).toList(), page.getNumber(),
				page.getSize(), page.getTotalElements());
	}

	@Transactional(readOnly = true)
	public PageResultat<DemandeClientVue> listerPourClient(int page, int taille) {
		Client c = garde.client();
		Page<Demande> r = demandes.findByPartenaireSocieteIdAndClientSocieteIdOrderByCreeLeDescIdDesc(
				c.partenaireSocieteId(), c.societeId(), pagination(page, taille));
		return new PageResultat<>(r.getContent().stream().map(DemandeService::vueClient).toList(), r.getNumber(),
				r.getSize(), r.getTotalElements());
	}

	/** Détail pour le partenaire : les notes internes ne sont lues et rendues qu'avec {@code demandes.traiter}. */
	@Transactional(readOnly = true)
	public DetailPartenaire detailPartenaire(Long id) {
		Partenaire p = garde.partenaire(GardeAcces.LIRE);
		boolean traite = garde.partenaireAvecUnDroit(GardeAcces.TRAITER).isPresent();
		Demande d = charger(p, id);
		List<Message> lus = traite ? messages.messagesDeLaDemandePourLePartenaire(d.getId())
				: messages.messagesPublicsDeLaDemande(d.getId());
		return new DetailPartenaire(vue(d), lus.stream().map(DemandeService::messageVue).toList(), traite);
	}

	/** Une demande du partenaire courant, sans ses messages (droit {@code demandes.lire}) ; sinon {@link Introuvable}. */
	@Transactional(readOnly = true)
	public DemandeVue demandePartenaire(Long id) {
		Partenaire p = garde.partenaire(GardeAcces.LIRE);
		return vue(charger(p, id));
	}

	/** Détail pour le client : UNIQUEMENT les messages publics (la requête fige la visibilité). */
	@Transactional(readOnly = true)
	public DetailClient detailClient(Long id) {
		Client c = garde.client();
		Demande d = chargerClient(c, id);
		List<MessageClientVue> lus = messages.messagesPublicsDeLaDemande(d.getId())
			.stream()
			.map(m -> new MessageClientVue(m.getId(), m.getAuteurNom(), m.getContenu(), m.getCreeLe(),
					m.getAuteurUserId() != null && m.getAuteurUserId() == c.userId()))
			.toList();
		return new DetailClient(vueClient(d), lus);
	}

	/**
	 * Demandes à traiter du partenaire courant (widget d'accueil) : NOUVELLE ou EN_COURS, non assignées ou assignées à
	 * l'utilisateur courant (l'utilisateur et le partenaire viennent de l'identité). {@code taille} est bornée à 50 (20
	 * par défaut) ; {@code total} compte toutes les demandes concernées, pas seulement celles rendues.
	 */
	@Transactional(readOnly = true)
	public PageResultat<DemandeVue> aTraiter(int taille) {
		Partenaire p = garde.partenaire(GardeAcces.LIRE);
		Page<Demande> page = demandes.aTraiterPourPartenaireSocieteId(p.societeId(), EN_COURS, p.userId(),
				pagination(0, taille));
		return new PageResultat<>(page.getContent().stream().map(DemandeService::vue).toList(), page.getNumber(),
				page.getSize(), page.getTotalElements());
	}

	/** Demandes NOUVELLE ou EN_COURS d'un client du partenaire (bandeau de la fiche client). */
	@Transactional(readOnly = true)
	public long compterEnCours(Long clientSocieteId) {
		Partenaire p = garde.partenaire(GardeAcces.LIRE);
		long client = garde.clientRattache(p, clientSocieteId);
		return demandes.countByPartenaireSocieteIdAndClientSocieteIdAndStatutIn(p.societeId(), client, EN_COURS);
	}

	/** Demandes NOUVELLE ou EN_COURS du partenaire (widget d'accueil). */
	@Transactional(readOnly = true)
	public long compterEnCoursPartenaire() {
		Partenaire p = garde.partenaire(GardeAcces.LIRE);
		return demandes.countByPartenaireSocieteIdAndStatutIn(p.societeId(), EN_COURS);
	}

	// ---- internes

	private Demande charger(Partenaire p, Long id) {
		if (id == null) {
			throw new Introuvable();
		}
		return demandes.findByIdAndPartenaireSocieteId(id, p.societeId()).orElseThrow(Introuvable::new);
	}

	private Demande chargerClient(Client c, Long id) {
		if (id == null) {
			throw new Introuvable();
		}
		return demandes.findByIdAndPartenaireSocieteIdAndClientSocieteId(id, c.partenaireSocieteId(), c.societeId())
			.orElseThrow(Introuvable::new);
	}

	/**
	 * Message système PRIVE (journal d'audit : qui, quand, quoi) ; jamais visible d'un client. Au plafond dur de
	 * {@value #MESSAGES_TOTAL_MAX} messages le journal ne s'étend plus : UNE dernière entrée « journal saturé » est écrite
	 * (une seule fois, elle peut dépasser le plafond d'une ligne) et chaque action non journalisée émet un WARN serveur
	 * (identifiant de la demande seulement, jamais de texte saisi). L'action métier, elle, reste acceptée.
	 */
	private void journal(Long demandeId, Long auteurUserId, String texte) {
		if (messages.compterMessagesDeLaDemande(demandeId) >= MESSAGES_TOTAL_MAX) {
			if (messages.compterJournalSature(demandeId) == 0) {
				Message fin = new Message(demandeId, VisibiliteMessage.PRIVE, Message.JOURNAL_SATURE);
				fin.setAuteurNom(Message.AUTEUR_SYSTEME);
				messages.save(fin);
			}
			JOURNAL.warning("demande " + demandeId + " : action non journalisée (journal saturé)");
			return;
		}
		Message m = new Message(demandeId, VisibiliteMessage.PRIVE, texte);
		m.setAuteurUserId(auteurUserId);
		m.setAuteurNom(Message.AUTEUR_SYSTEME);
		messages.save(m);
	}

	/**
	 * Enregistre une MISE À JOUR et vide le contexte tout de suite : un conflit de version (la demande a changé
	 * entre-temps) devient une erreur neutre au lieu d'écraser la modification concurrente (par exemple ressusciter une
	 * demande annulée). La transaction est alors annulée.
	 */
	private void enregistrer(Demande d) {
		try {
			demandes.save(d);
			demandes.flush();
		}
		catch (OptimisticLockingFailureException e) {
			throw new DonneeInvalide("La demande vient d'être modifiée : réessayez.");
		}
	}

	private void compter(long userId) {
		if (!limiteur.tenter(userId)) {
			throw new DonneeInvalide("Trop de demandes créées récemment : réessayez plus tard.");
		}
	}

	private static Pageable pagination(int page, int taille) {
		int t = taille <= 0 ? TAILLE_DEFAUT : Math.min(taille, TAILLE_MAX);
		return PageRequest.of(Math.min(Math.max(page, 0), PAGE_MAX), t);
	}

	private static DemandeVue vue(Demande d) {
		return new DemandeVue(d.getId(), d.getReference(), d.getClientSocieteId(), d.getDemandeurNom(),
				d.getDemandeurEmail(), d.getDemandeurTelephone(), d.getTitre(), d.getDescription(), d.getType(),
				d.getCanal(), d.getPriorite(), d.getStatut(), d.getCreeParUserId(), d.getAssigneUserId(),
				d.getCreeLe(), d.getMajLe());
	}

	private static DemandeClientVue vueClient(Demande d) {
		return new DemandeClientVue(d.getId(), d.getReference(), d.getTitre(), d.getDescription(), d.getType(),
				d.getStatut(), d.getCreeLe(), d.getMajLe());
	}

	private static MessageVue messageVue(Message m) {
		return new MessageVue(m.getId(), m.getVisibilite(), m.getAuteurUserId(), m.getAuteurNom(), m.getContenu(),
				m.getCreeLe());
	}

	// ---- validation (messages neutres : jamais la valeur saisie)

	/** Type de la liste fermée ; absent : AUTRE ; la casse et les espaces ne sont pas corrigés. */
	private static String type(String type) {
		if (type == null) {
			return TypeDemande.AUTRE.name();
		}
		if (!TYPES.contains(type)) {
			throw new DonneeInvalide("Type invalide.");
		}
		return type;
	}

	private static String titre(String titre) {
		return texteBrut(titre, TITRE_MAX, "Titre", false);
	}

	private static String texte(String texte, int max, String libelle) {
		return texteBrut(texte, max, libelle, true);
	}

	/** Texte brut : fins de ligne normalisées, rogné, non vide, borné, sans caractère de contrôle (hors retours à la ligne et tabulations si multiligne). */
	private static String texteBrut(String valeur, int max, String libelle, boolean multiligne) {
		if (valeur == null) {
			throw new DonneeInvalide(libelle + " obligatoire.");
		}
		String t = valeur.replace("\r\n", "\n").strip();
		if (t.isEmpty()) {
			throw new DonneeInvalide(libelle + " obligatoire.");
		}
		if (t.length() > max) {
			throw new DonneeInvalide(libelle + " trop long (" + max + " caractères au plus).");
		}
		if (aControle(t, multiligne) || aCaractereDeFormat(t, multiligne)) {
			throw new DonneeInvalide(libelle + " : caractères non autorisés.");
		}
		return t;
	}

	/**
	 * Caractères de FORMAT Unicode qui trompent l'affichage : bidirectionnalité (U+202A à U+202E, U+2066 à U+2069 et la
	 * marque U+061C), toujours refusée ; en plus, pour un champ d'une ligne, largeur nulle (U+200B), marques directionnelles
	 * (U+200E, U+200F), opérateurs invisibles (U+2060 à U+2064), séparateurs de ligne et de paragraphe (U+2028, U+2029) et
	 * marque d'ordre des octets (U+FEFF). U+200C et U+200D restent permis : ils sont nécessaires au persan et aux écritures
	 * indiennes.
	 */
	private static boolean aCaractereDeFormat(String t, boolean multiligne) {
		for (int i = 0; i < t.length(); i++) {
			char c = t.charAt(i);
			boolean bidi = (c >= 0x202a && c <= 0x202e) || (c >= 0x2066 && c <= 0x2069) || c == 0x061c;
			boolean invisible = c == 0x200b || c == 0x200e || c == 0x200f || (c >= 0x2060 && c <= 0x2064)
					|| c == 0x2028 || c == 0x2029 || c == 0xfeff;
			if (bidi || (invisible && !multiligne)) {
				return true;
			}
		}
		return false;
	}

	private static boolean aControle(String t, boolean multiligne) {
		for (int i = 0; i < t.length(); i++) {
			char c = t.charAt(i);
			boolean permis = multiligne && (c == '\n' || c == '\t');
			if ((c < 0x20 || c == 0x7f || (c >= 0x80 && c < 0xa0)) && !permis) {
				return true;
			}
		}
		return false;
	}

	private static String nom(String nom, boolean obligatoire) {
		if (nom == null || nom.isBlank()) {
			if (obligatoire) {
				throw new DonneeInvalide("Nom obligatoire.");
			}
			return null;
		}
		return texteBrut(nom, NOM_MAX, "Nom", false);
	}

	private static String email(String email, boolean obligatoire) {
		if (email == null || email.isBlank()) {
			if (obligatoire) {
				throw new DonneeInvalide("Courriel obligatoire.");
			}
			return null;
		}
		String e = email.strip();
		if (e.length() > EMAIL_MAX || aCaractereDeFormat(e, false) || !EMAIL.matcher(e).matches()) {
			throw new DonneeInvalide("Courriel invalide.");
		}
		return e;
	}

	private static String telephone(String telephone) {
		if (telephone == null || telephone.isBlank()) {
			return null;
		}
		String t = telephone.strip();
		if (t.length() > TELEPHONE_MAX || aCaractereDeFormat(t, false) || !TELEPHONE.matcher(t).matches()) {
			throw new DonneeInvalide("Téléphone invalide.");
		}
		return t;
	}

	/** Motif LIKE sûr : minuscules, joker saisis ({@code % _}) et caractère d'échappement ({@code !}) échappés par {@code !}. */
	private static String motif(String texte) {
		if (texte == null || texte.isBlank()) {
			return "%";
		}
		String t = texte.strip();
		if (t.length() > TEXTE_RECHERCHE_MAX || aControle(t, false) || aCaractereDeFormat(t, false)) {
			throw new DonneeInvalide("Texte de recherche invalide.");
		}
		String echappe = t.toLowerCase(Locale.ROOT).replace("!", "!!").replace("%", "!%").replace("_", "!_");
		return "%" + echappe + "%";
	}

}
