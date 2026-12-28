package com.logicielpourtous.site.plugins.demandes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.logicielpourtous.site.plugins.demandes.DemandeService.FiltreListe;
import com.logicielpourtous.site.plugins.demandes.DemandeService.PageResultat;
import com.logicielpourtous.site.plugins.demandes.DoublesDemandes.DemandesEnMemoire;
import com.logicielpourtous.site.plugins.demandes.DoublesDemandes.MessagesEnMemoire;
import com.logicielpourtous.site.sdk.AnnuaireClientsContrat;
import com.logicielpourtous.site.sdk.AnnuaireClientsContrat.ClientResume;
import com.logicielpourtous.site.sdk.AnnuaireClientsContrat.FicheClient;
import com.logicielpourtous.site.sdk.DemandesContrat;
import com.logicielpourtous.site.sdk.DemandesContrat.CreationDemande;
import com.logicielpourtous.site.sdk.DemandesContrat.DemandeResume;
import com.logicielpourtous.site.sdk.DemandesContrat.ResultatCreation;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante;
import com.logicielpourtous.site.sdk.PartenairePrincipalContrat;
import java.lang.reflect.RecordComponent;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * Fournisseur du contrat {@link DemandesContrat} : mêmes règles que le service (vrai service, dépôts en mémoire), refus
 * sans détail ({@link SecurityException}), saisie invalide ({@link IllegalArgumentException}), identité jamais passée en
 * paramètre.
 */
class DemandesContratImplTest {

	private static final long USER = 11L;
	private static final long MOI = 5L;
	private static final long CLIENT_A = 9L;
	private static final long CLIENT_AUTRE = 8L;
	private static final long AUTRE_PARTENAIRE = 999L;

	private IdentiteContrat identite;
	private AnnuaireClientsContrat annuaire;
	private DemandesEnMemoire demandes;
	private MessagesEnMemoire messages;
	private DemandeService service;
	private DemandesContrat contrat;
	private final Set<String> droits = ConcurrentHashMap.newKeySet();

	private static FicheClient fiche(long client, Long partenaire) {
		return new FicheClient(new ClientResume(client, null, null, "PARTENAIRE", "Client"), partenaire, List.of());
	}

	@BeforeEach
	void preparer() {
		identite = mock(IdentiteContrat.class);
		annuaire = mock(AnnuaireClientsContrat.class);
		demandes = new DemandesEnMemoire();
		messages = new MessagesEnMemoire();
		when(annuaire.autorise(anyLong(), anyLong(), anyString()))
			.thenAnswer(i -> droits.contains(i.getArgument(0) + ":" + i.getArgument(1) + ":" + i.getArgument(2)));
		when(annuaire.fiche(CLIENT_A)).thenReturn(Optional.of(fiche(CLIENT_A, MOI)));
		when(annuaire.fiche(CLIENT_AUTRE)).thenReturn(Optional.of(fiche(CLIENT_AUTRE, AUTRE_PARTENAIRE)));
		service = new DemandeService(new GardeAcces(identite, annuaire), demandes, messages,
				new ReferenceDemande(demandes, Clock.systemUTC()), new LimiteurCreations(),
				mock(PartenairePrincipalContrat.class));
		contrat = new DemandesContratImpl(service);
		enPartenaire("demandes.lire", "demandes.creer");
	}

	private void enPartenaire(String... accordes) {
		droits.clear();
		for (String d : accordes) {
			droits.add(USER + ":" + MOI + ":" + d);
		}
		when(identite.courante()).thenReturn(new IdentiteCourante(USER, Set.of("PARTENAIRE"), MOI, 1L, null));
	}

	private static CreationDemande creation(long client, String canal) {
		return new CreationDemande(client, "DEVIS", "Devis imprimante", "Description du devis", canal);
	}

	// ---- sans identité, sans droit, mauvais client : refus sans détail

	@Test
	void sansIdentiteToutEstRefuseSansRienLireNiEcrire() {
		when(identite.courante()).thenThrow(new IllegalStateException("hors requête"));
		assertThatThrownBy(() -> contrat.creerDemande(creation(CLIENT_A, "COURRIEL"))).isInstanceOf(SecurityException.class);
		assertThatThrownBy(() -> contrat.demandesDuClient(CLIENT_A, 10)).isInstanceOf(SecurityException.class);
		assertThatThrownBy(() -> contrat.compterEnCours(CLIENT_A)).isInstanceOf(SecurityException.class);
		org.mockito.Mockito.doReturn(new IdentiteCourante(null, Set.of(), null, null, null)).when(identite).courante();
		assertThatThrownBy(() -> contrat.compterEnCours(CLIENT_A)).isInstanceOf(SecurityException.class);
		assertThat(demandes.lectures.get() + demandes.ecritures.get() + messages.ecritures.get()).isZero();
	}

	@Test
	void sansLeDroitCorrespondantChaqueMethodeEstRefusee() {
		enPartenaire("demandes.lire");
		assertThatThrownBy(() -> contrat.creerDemande(creation(CLIENT_A, "COURRIEL"))).isInstanceOf(SecurityException.class);
		enPartenaire("demandes.creer");
		assertThatThrownBy(() -> contrat.demandesDuClient(CLIENT_A, 10)).isInstanceOf(SecurityException.class);
		assertThatThrownBy(() -> contrat.compterEnCours(CLIENT_A)).isInstanceOf(SecurityException.class);
		assertThat(demandes.ecritures.get()).isZero();
	}

	@Test
	void unClientDUnAutrePartenaireInconnuOuMalFormeDonneLeMemeRefusSansDetail() {
		List<String> messagesErreur = new ArrayList<>();
		for (long client : new long[] { CLIENT_AUTRE, 424242L, 0L, -3L }) {
			messagesErreur.add(refus(() -> contrat.compterEnCours(client)));
			messagesErreur.add(refus(() -> contrat.demandesDuClient(client, 10)));
			messagesErreur.add(refus(() -> contrat.creerDemande(creation(client, "COURRIEL"))));
		}
		assertThat(messagesErreur).hasSize(12).doesNotContainNull().containsOnly(messagesErreur.get(0));
		assertThat(messagesErreur.get(0)).doesNotContain("8").doesNotContain("999").doesNotContain("introuvable");
		assertThat(demandes.ecritures.get()).isZero();
	}

	private static String refus(Runnable r) {
		try {
			r.run();
		}
		catch (SecurityException e) {
			return e.getMessage() == null ? "" : e.getMessage();
		}
		throw new AssertionError("SecurityException attendue");
	}

	// ---- création

	@Test
	void creerDemandeCreeAuNomDuPartenaireDeLIdentiteEtDeLUtilisateurCourant() {
		ResultatCreation r = contrat.creerDemande(creation(CLIENT_A, "COURRIEL"));
		assertThat(r.reference()).matches("D-\\d{4}-\\d{6}");
		assertThat(demandes.lignes).hasSize(1);
		Demande d = demandes.lignes.get(0);
		assertThat(d.getId()).isEqualTo(r.id());
		assertThat(d.getPartenaireSocieteId()).isEqualTo(MOI);
		assertThat(d.getCreeParUserId()).isEqualTo(USER);
		assertThat(d.getClientSocieteId()).isEqualTo(CLIENT_A);
		assertThat(d.getCanal()).isEqualTo(CanalDemande.COURRIEL);
		assertThat(d.getStatut()).isEqualTo(StatutDemande.NOUVELLE);
		assertThat(d.getType()).isEqualTo("DEVIS");
	}

	@Test
	void lePartenaireVientDeLIdentiteJamaisDuContrat() {
		enPartenaire("demandes.lire", "demandes.creer");
		// aucune signature du contrat ne reçoit d'identifiant d'utilisateur ni de partenaire (hors le client demandé)
		for (var m : DemandesContrat.class.getMethods()) {
			assertThat(m.getName()).doesNotContain("Partenaire").doesNotContain("User");
		}
		for (RecordComponent c : CreationDemande.class.getRecordComponents()) {
			assertThat(c.getName()).doesNotContain("partenaire").doesNotContain("user");
		}
		// un utilisateur d'un autre partenaire (societe 999) qui a le droit chez lui ne crée pas pour un client de MOI
		droits.add(USER + ":" + AUTRE_PARTENAIRE + ":demandes.creer");
		when(identite.courante()).thenReturn(new IdentiteCourante(USER, Set.of("PARTENAIRE"), AUTRE_PARTENAIRE, 1L, null));
		assertThatThrownBy(() -> contrat.creerDemande(creation(CLIENT_A, "TELEPHONE"))).isInstanceOf(SecurityException.class);
		assertThat(demandes.lignes).isEmpty();
	}

	@Test
	void seulsLesCanauxTelephoneEtCourrielSontAcceptesPourUnAppelantPlugin() {
		assertThat(contrat.creerDemande(creation(CLIENT_A, "TELEPHONE")).id()).isPositive();
		assertThat(contrat.creerDemande(creation(CLIENT_A, "COURRIEL")).id()).isPositive();
		int avant = demandes.lignes.size();
		for (String canal : new String[] { "ESPACE_CLIENT", "SITE_WEB", "PIRATE", "courriel", "", "  ", null }) {
			assertThatThrownBy(() -> contrat.creerDemande(creation(CLIENT_A, canal))).as("canal " + canal)
				.isInstanceOf(IllegalArgumentException.class);
		}
		assertThat(demandes.lignes).hasSize(avant);
	}

	@Test
	void titreDescriptionEtTypeInvalidesDonnentIllegalArgumentException() {
		for (CreationDemande c : List.of(
				new CreationDemande(CLIENT_A, "DEVIS", null, "d", "COURRIEL"),
				new CreationDemande(CLIENT_A, "DEVIS", "   ", "d", "COURRIEL"),
				new CreationDemande(CLIENT_A, "DEVIS", "x".repeat(201), "d", "COURRIEL"),
				new CreationDemande(CLIENT_A, "DEVIS", "t", null, "COURRIEL"),
				new CreationDemande(CLIENT_A, "DEVIS", "t", "x".repeat(10_001), "COURRIEL"),
				new CreationDemande(CLIENT_A, "DEVIS", "t\u0000", "d", "COURRIEL"),
				new CreationDemande(CLIENT_A, "PIRATE", "t", "d", "COURRIEL"))) {
			assertThatThrownBy(() -> contrat.creerDemande(c)).as(c.toString()).isInstanceOf(IllegalArgumentException.class);
		}
		assertThatThrownBy(() -> contrat.creerDemande(null)).isInstanceOf(IllegalArgumentException.class);
		assertThat(demandes.lignes).isEmpty();
	}

	@Test
	void leRefusDeSecuritePasseAvantLaValidationDeLaSaisie() {
		// un appelant sans droit ne peut pas distinguer « saisie invalide » : il reçoit le même refus
		enPartenaire("demandes.lire");
		assertThatThrownBy(() -> contrat.creerDemande(creation(CLIENT_A, "SITE_WEB"))).isInstanceOf(SecurityException.class);
		assertThatThrownBy(() -> contrat.creerDemande(creation(CLIENT_AUTRE, "SITE_WEB"))).isInstanceOf(SecurityException.class);
		enPartenaire("demandes.lire", "demandes.creer");
		assertThatThrownBy(() -> contrat.creerDemande(creation(CLIENT_AUTRE, "SITE_WEB"))).isInstanceOf(SecurityException.class);
	}

	@Test
	void leRefusDeSecuritePasseAvantLaValidationDeLaLimite() {
		when(identite.courante()).thenThrow(new IllegalStateException("hors requête"));
		for (int limite : new int[] { 0, -1, 10 }) {
			assertThatThrownBy(() -> contrat.demandesDuClient(CLIENT_A, limite)).as("sans identité, limite " + limite)
				.isInstanceOf(SecurityException.class);
		}
		org.mockito.Mockito.reset(identite);
		enPartenaire("demandes.creer"); // sans le droit de lecture
		assertThatThrownBy(() -> contrat.demandesDuClient(CLIENT_A, 0)).isInstanceOf(SecurityException.class);
		enPartenaire("demandes.lire");
		assertThatThrownBy(() -> contrat.demandesDuClient(CLIENT_AUTRE, 0)).isInstanceOf(SecurityException.class);
		assertThatThrownBy(() -> contrat.demandesDuClient(424242L, -5)).isInstanceOf(SecurityException.class);
		// autorisé : seulement alors la limite invalide est signalée comme une saisie invalide
		assertThatThrownBy(() -> contrat.demandesDuClient(CLIENT_A, 0)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> contrat.demandesDuClient(CLIENT_A, -1)).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void uneCreationViaLeContratEstJournaliseeCommeTelle() {
		ResultatCreation r = contrat.creerDemande(creation(CLIENT_A, "COURRIEL"));
		assertThat(messages.lignes).filteredOn(m -> m.getDemandeId().equals(r.id()))
			.extracting(Message::getContenu)
			.anyMatch(c -> c.contains("via contrat"));
		// la saisie du partenaire par le service, elle, n'est pas marquée
		long manuelle = service.creerParPartenaire(new DemandeService.CreationPartenaire(CLIENT_A, null, null, null,
				"DEVIS", "t", "d", CanalDemande.TELEPHONE, null)).id();
		assertThat(messages.lignes).filteredOn(m -> m.getDemandeId().equals(manuelle))
			.extracting(Message::getContenu)
			.noneMatch(c -> c.contains("via contrat"));
	}

	// ---- une demande par identifiant

	@Test
	void demandeRendLeResumeSansDonneePriveeDUneDemandeDuPartenaire() {
		long id = demandes.poser(MOI, CLIENT_A, "Mienne", StatutDemande.NOUVELLE).getId();
		DemandeResume r = contrat.demande(id);
		assertThat(r.id()).isEqualTo(id);
		assertThat(r.titre()).isEqualTo("Mienne");
		assertThat(r.statut()).isEqualTo("NOUVELLE");
		assertThat(r.reference()).startsWith("D-");
	}

	@Test
	void demandeInconnueOuDUnAutrePartenaireOuSansDroitDonneLeMemeRefus() {
		long etrangere = demandes.poser(AUTRE_PARTENAIRE, CLIENT_A, "Etrangere", StatutDemande.NOUVELLE).getId();
		long mienne = demandes.poser(MOI, CLIENT_A, "Mienne", StatutDemande.NOUVELLE).getId();
		List<String> erreurs = new ArrayList<>();
		erreurs.add(refus(() -> contrat.demande(etrangere)));
		erreurs.add(refus(() -> contrat.demande(424242L)));
		erreurs.add(refus(() -> contrat.demande(-1L)));
		enPartenaire("demandes.creer"); // sans le droit de lecture
		erreurs.add(refus(() -> contrat.demande(mienne)));
		when(identite.courante()).thenThrow(new IllegalStateException("hors requête"));
		erreurs.add(refus(() -> contrat.demande(mienne)));
		assertThat(erreurs).hasSize(5).containsOnly(erreurs.get(0));
	}

	// ---- lecture

	@Test
	void demandesDuClientNeRendQueCellesDuClientDuPartenaireCourantEtSansDonneePrivee() {
		demandes.poser(MOI, CLIENT_A, "Mienne", StatutDemande.NOUVELLE);
		demandes.poser(MOI, 77L, "Autre client", StatutDemande.NOUVELLE);
		demandes.poser(AUTRE_PARTENAIRE, CLIENT_A, "Etrangere", StatutDemande.NOUVELLE);
		List<DemandeResume> l = contrat.demandesDuClient(CLIENT_A, 10);
		assertThat(l).extracting(DemandeResume::titre).containsExactly("Mienne");
		DemandeResume r = l.get(0);
		assertThat(r.statut()).isEqualTo("NOUVELLE");
		assertThat(r.type()).isNotBlank();
		assertThat(r.reference()).startsWith("D-");
		// le résumé n'a que ces six composantes : ni message, ni description, ni coordonnées, ni assigné
		assertThat(DemandeResume.class.getRecordComponents()).extracting(RecordComponent::getName)
			.containsExactly("id", "reference", "titre", "type", "statut", "creeLe");
	}

	@Test
	void limiteBorneeACinquanteEtLimiteInvalideRefusee() {
		DemandeService espion = mock(DemandeService.class);
		when(espion.lister(any())).thenReturn(new PageResultat<>(List.of(), 0, 50, 0));
		DemandesContrat c = new DemandesContratImpl(espion);
		c.demandesDuClient(CLIENT_A, 1000);
		c.demandesDuClient(CLIENT_A, Integer.MAX_VALUE);
		c.demandesDuClient(CLIENT_A, 7);
		ArgumentCaptor<FiltreListe> f = ArgumentCaptor.forClass(FiltreListe.class);
		verify(espion, org.mockito.Mockito.times(3)).lister(f.capture());
		assertThat(f.getAllValues()).extracting(FiltreListe::taille).containsExactly(50, 50, 7);
		assertThat(f.getAllValues()).extracting(FiltreListe::clientSocieteId).containsOnly(CLIENT_A);
		assertThat(f.getAllValues()).extracting(FiltreListe::page).containsOnly(0);
		assertThatThrownBy(() -> c.demandesDuClient(CLIENT_A, 0)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> c.demandesDuClient(CLIENT_A, -1)).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void avecLeVraiServiceMilleDemandesRendentAuPlusCinquanteResumes() {
		for (int i = 0; i < 60; i++) {
			demandes.poser(MOI, CLIENT_A, "T" + i, StatutDemande.NOUVELLE);
		}
		assertThat(contrat.demandesDuClient(CLIENT_A, 1000)).hasSize(50);
	}

	@Test
	void compterEnCoursNeCompteQueNouvellesEtEnCoursDuClientDuPartenaire() {
		demandes.poser(MOI, CLIENT_A, "a", StatutDemande.NOUVELLE);
		demandes.poser(MOI, CLIENT_A, "b", StatutDemande.EN_COURS);
		demandes.poser(MOI, CLIENT_A, "c", StatutDemande.TERMINEE);
		demandes.poser(MOI, CLIENT_A, "d", StatutDemande.ANNULEE);
		demandes.poser(MOI, 77L, "e", StatutDemande.NOUVELLE);
		demandes.poser(AUTRE_PARTENAIRE, CLIENT_A, "f", StatutDemande.NOUVELLE);
		assertThat(contrat.compterEnCours(CLIENT_A)).isEqualTo(2);
	}

}
