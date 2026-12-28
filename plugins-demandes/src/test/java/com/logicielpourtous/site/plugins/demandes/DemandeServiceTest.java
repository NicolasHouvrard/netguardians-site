package com.logicielpourtous.site.plugins.demandes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.logicielpourtous.site.plugins.demandes.DemandeService.CreationClient;
import com.logicielpourtous.site.plugins.demandes.DemandeService.CreationPartenaire;
import com.logicielpourtous.site.plugins.demandes.DemandeService.CreationWeb;
import com.logicielpourtous.site.plugins.demandes.DemandeService.DemandeClientVue;
import com.logicielpourtous.site.plugins.demandes.DemandeService.DemandeVue;
import com.logicielpourtous.site.plugins.demandes.DemandeService.DetailClient;
import com.logicielpourtous.site.plugins.demandes.DemandeService.DetailPartenaire;
import com.logicielpourtous.site.plugins.demandes.DemandeService.FiltreListe;
import com.logicielpourtous.site.plugins.demandes.DemandeService.MessageClientVue;
import com.logicielpourtous.site.plugins.demandes.DemandeService.MessageVue;
import com.logicielpourtous.site.plugins.demandes.DemandeService.PageResultat;
import com.logicielpourtous.site.plugins.demandes.DoublesDemandes.DemandesEnMemoire;
import com.logicielpourtous.site.plugins.demandes.DoublesDemandes.MessagesEnMemoire;
import com.logicielpourtous.site.sdk.AnnuaireClientsContrat;
import com.logicielpourtous.site.sdk.AnnuaireClientsContrat.ClientResume;
import com.logicielpourtous.site.sdk.AnnuaireClientsContrat.FicheClient;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante;
import com.logicielpourtous.site.sdk.PartenairePrincipalContrat;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DemandeServiceTest {

	/** Partenaire (société 5, utilisateur 11) ; clients 9 et 10 de ce partenaire ; client 8 d'un AUTRE partenaire (999). */
	private static final long USER = 11L;

	private static final long MOI = 5L;

	private static final long CLIENT_A = 9L;

	private static final long CLIENT_B = 10L;

	private static final long CLIENT_AUTRE = 8L;

	private static final long AUTRE_PARTENAIRE = 999L;

	private IdentiteContrat identite;

	private AnnuaireClientsContrat annuaire;

	private PartenairePrincipalContrat principal;

	private DemandesEnMemoire demandes;

	private MessagesEnMemoire messages;

	private DemandeService service;

	private final Set<String> droits = ConcurrentHashMap.newKeySet();

	private static FicheClient fiche(long client, Long partenaire) {
		return new FicheClient(new ClientResume(client, null, null, "PARTENAIRE", "Client"), partenaire, List.of());
	}

	@BeforeEach
	void preparer() {
		identite = mock(IdentiteContrat.class);
		annuaire = mock(AnnuaireClientsContrat.class);
		principal = mock(PartenairePrincipalContrat.class);
		demandes = new DemandesEnMemoire();
		messages = new MessagesEnMemoire();
		when(annuaire.autorise(anyLong(), anyLong(), anyString()))
			.thenAnswer(i -> droits.contains(i.getArgument(0) + ":" + i.getArgument(1) + ":" + i.getArgument(2)));
		when(annuaire.fiche(CLIENT_A)).thenReturn(Optional.of(fiche(CLIENT_A, MOI)));
		when(annuaire.fiche(CLIENT_B)).thenReturn(Optional.of(fiche(CLIENT_B, MOI)));
		when(annuaire.fiche(CLIENT_AUTRE)).thenReturn(Optional.of(fiche(CLIENT_AUTRE, AUTRE_PARTENAIRE)));
		when(principal.societeId()).thenReturn(Optional.of(MOI));
		service = nouveauService(new LimiteurCreations());
		enPartenaire("demandes.lire", "demandes.creer", "demandes.traiter");
	}

	private DemandeService nouveauService(LimiteurCreations limiteur) {
		return new DemandeService(new GardeAcces(identite, annuaire), demandes, messages,
				new ReferenceDemande(demandes, Clock.systemUTC()), limiteur, principal);
	}

	private void enPartenaire(String... accordes) {
		droits.clear();
		for (String d : accordes) {
			droits.add(USER + ":" + MOI + ":" + d);
		}
		when(identite.courante()).thenReturn(new IdentiteCourante(USER, Set.of("PARTENAIRE"), MOI, 1L, null));
	}

	private void enClient(long user, long societe, Long partenaire) {
		droits.clear();
		droits.add(user + ":" + societe + ":demandes.client");
		when(annuaire.fiche(societe)).thenReturn(Optional.of(fiche(societe, partenaire)));
		when(identite.courante()).thenReturn(new IdentiteCourante(user, Set.of("CLIENT"), societe, 1L, null));
	}

	private void aucunAcces() {
		assertThat(demandes.lectures.get()).as("lectures de demandes").isZero();
		assertThat(demandes.ecritures.get()).as("écritures de demandes").isZero();
		assertThat(messages.lecturesPubliques.get() + messages.lecturesPartenaire.get()).as("lectures messages")
			.isZero();
		assertThat(messages.ecritures.get()).as("écritures messages").isZero();
	}

	private static CreationPartenaire saisie(Long client, String titre) {
		return new CreationPartenaire(client, "Alice", "alice@example.org", "0102030405", "ASSISTANCE", titre,
				"Description de la demande", CanalDemande.TELEPHONE, PrioriteDemande.HAUTE);
	}

	private long creerDemande(Long client) {
		return service.creerParPartenaire(saisie(client, "Titre")).id();
	}

	// ---- droits et identité : refus sans aucun accès

	@Test
	void sansIdentiteToutEstRefuseSansAccesAuxDepots() {
		when(identite.courante()).thenThrow(new IllegalStateException("hors requête"));
		assertThatThrownBy(() -> service.creerParPartenaire(saisie(null, "T"))).isInstanceOf(AccesRefuse.class);
		assertThatThrownBy(() -> service.creerParClient(new CreationClient("AUTRE", "T", "D")))
			.isInstanceOf(AccesRefuse.class);
		assertThatThrownBy(() -> service.lister(FiltreListe.tout())).isInstanceOf(AccesRefuse.class);
		assertThatThrownBy(() -> service.detailPartenaire(101L)).isInstanceOf(AccesRefuse.class);
		assertThatThrownBy(() -> service.detailClient(101L)).isInstanceOf(AccesRefuse.class);
		assertThatThrownBy(() -> service.listerPourClient(0, 10)).isInstanceOf(AccesRefuse.class);
		assertThatThrownBy(() -> service.ajouterMessagePartenaire(101L, VisibiliteMessage.PUBLIC, "x"))
			.isInstanceOf(AccesRefuse.class);
		assertThatThrownBy(() -> service.changerStatut(101L, StatutDemande.TERMINEE)).isInstanceOf(AccesRefuse.class);
		assertThatThrownBy(() -> service.compterEnCours(CLIENT_A)).isInstanceOf(AccesRefuse.class);
		aucunAcces();
	}

	@Test
	void exigerDroitClientRefuseSansIdentiteDeClientRattacheEtNeLitRien() {
		enClient(30L, CLIENT_A, MOI);
		service.exigerDroitClient();
		enPartenaire("demandes.lire", "demandes.traiter", "demandes.creer");
		assertThatThrownBy(() -> service.exigerDroitClient()).isInstanceOf(AccesRefuse.class);
		enClient(31L, CLIENT_AUTRE, null);
		assertThatThrownBy(() -> service.exigerDroitClient()).isInstanceOf(AccesRefuse.class);
		when(identite.courante()).thenThrow(new IllegalStateException("hors requête"));
		assertThatThrownBy(() -> service.exigerDroitClient()).isInstanceOf(AccesRefuse.class);
		aucunAcces();
	}

	@Test
	void exigerDroitCreationRefuseSansLeDroitCreerSansAucunAcces() {
		service.exigerDroitCreation();
		enPartenaire("demandes.lire", "demandes.traiter");
		assertThatThrownBy(() -> service.exigerDroitCreation()).isInstanceOf(AccesRefuse.class);
		when(identite.courante()).thenThrow(new IllegalStateException("hors requête"));
		assertThatThrownBy(() -> service.exigerDroitCreation()).isInstanceOf(AccesRefuse.class);
		aucunAcces();
	}

	@Test
	void sansLeDroitCreerRienNEstLuNiEcrit() {
		enPartenaire("demandes.lire", "demandes.traiter");
		assertThatThrownBy(() -> service.creerParPartenaire(saisie(CLIENT_A, "T"))).isInstanceOf(AccesRefuse.class);
		aucunAcces();
		verify(annuaire, never()).fiche(anyLong());
	}

	@Test
	void sansLeDroitTraiterAucuneActionDeTraitementNiAccesAuxDepots() {
		enPartenaire("demandes.lire", "demandes.creer");
		assertThatThrownBy(() -> service.changerStatut(101L, StatutDemande.TERMINEE)).isInstanceOf(AccesRefuse.class);
		assertThatThrownBy(() -> service.changerPriorite(101L, PrioriteDemande.BASSE)).isInstanceOf(AccesRefuse.class);
		assertThatThrownBy(() -> service.changerType(101L, "DEVIS")).isInstanceOf(AccesRefuse.class);
		assertThatThrownBy(() -> service.rattacherClient(101L, CLIENT_A)).isInstanceOf(AccesRefuse.class);
		assertThatThrownBy(() -> service.sePrendreEnCharge(101L)).isInstanceOf(AccesRefuse.class);
		assertThatThrownBy(() -> service.seLiberer(101L)).isInstanceOf(AccesRefuse.class);
		aucunAcces();
	}

	@Test
	void sansLeDroitLireNiListeNiDetailNiComptage() {
		enPartenaire("demandes.creer", "demandes.traiter");
		assertThatThrownBy(() -> service.lister(FiltreListe.tout())).isInstanceOf(AccesRefuse.class);
		assertThatThrownBy(() -> service.detailPartenaire(101L)).isInstanceOf(AccesRefuse.class);
		assertThatThrownBy(() -> service.compterEnCours(CLIENT_A)).isInstanceOf(AccesRefuse.class);
		assertThatThrownBy(() -> service.compterEnCoursPartenaire()).isInstanceOf(AccesRefuse.class);
		aucunAcces();
	}

	@Test
	void unDroitSurUneAutreSocieteNeDonneRien() {
		droits.clear();
		droits.add(USER + ":" + AUTRE_PARTENAIRE + ":demandes.lire");
		assertThatThrownBy(() -> service.lister(FiltreListe.tout())).isInstanceOf(AccesRefuse.class);
		aucunAcces();
	}

	// ---- isolation : même 404 pour inconnue, autre partenaire, autre client

	@Test
	void inconnueAutrePartenaireEtAutreClientDonnentLeMemeIntrouvable() {
		Demande etrangere = demandes.poser(AUTRE_PARTENAIRE, CLIENT_AUTRE, "Etrangere", StatutDemande.NOUVELLE);
		List<String> messagesErreur = new ArrayList<>();
		for (long id : new long[] { etrangere.getId(), 424242L }) {
			messagesErreur.add(catchIntrouvable(() -> service.detailPartenaire(id)));
			messagesErreur.add(catchIntrouvable(() -> service.changerStatut(id, StatutDemande.TERMINEE)));
			messagesErreur.add(catchIntrouvable(() -> service.changerPriorite(id, PrioriteDemande.BASSE)));
			messagesErreur.add(catchIntrouvable(() -> service.changerType(id, "DEVIS")));
			messagesErreur.add(catchIntrouvable(() -> service.rattacherClient(id, CLIENT_A)));
			messagesErreur.add(catchIntrouvable(() -> service.sePrendreEnCharge(id)));
			messagesErreur.add(catchIntrouvable(() -> service.seLiberer(id)));
			messagesErreur.add(catchIntrouvable(() -> service.ajouterMessagePartenaire(id, VisibiliteMessage.PUBLIC, "x")));
		}
		assertThat(new HashSet<>(messagesErreur)).hasSize(1);
		assertThat(demandes.ecritures.get()).isZero();
		assertThat(messages.ecritures.get()).isZero();
		assertThat(demandes.lignes.get(0).getStatut()).isEqualTo(StatutDemande.NOUVELLE);
	}

	private static String catchIntrouvable(Runnable r) {
		try {
			r.run();
		}
		catch (Introuvable e) {
			return e.getMessage();
		}
		throw new AssertionError("Introuvable attendu");
	}

	@Test
	void unClientNeVoitNiNeTouchePasLaDemandeDUnAutreClientDuMemePartenaire() {
		Demande dA = demandes.poser(MOI, CLIENT_A, "De A", StatutDemande.EN_COURS);
		enClient(30L, CLIENT_B, MOI);
		String m1 = catchIntrouvable(() -> service.detailClient(dA.getId()));
		String m2 = catchIntrouvable(() -> service.ajouterMessageClient(dA.getId(), "intrus"));
		String m3 = catchIntrouvable(() -> service.detailClient(777L));
		assertThat(m1).isEqualTo(m2).isEqualTo(m3);
		assertThat(messages.ecritures.get()).isZero();
		assertThat(demandes.ecritures.get()).isZero();
		assertThat(service.listerPourClient(0, 10).elements()).isEmpty();
	}

	@Test
	void unClientDUnAutrePartenaireNeVoitRienDeCePartenaire() {
		Demande dA = demandes.poser(MOI, CLIENT_A, "De A", StatutDemande.EN_COURS);
		enClient(31L, CLIENT_AUTRE, AUTRE_PARTENAIRE);
		assertThatThrownBy(() -> service.detailClient(dA.getId())).isInstanceOf(Introuvable.class);
		assertThat(service.listerPourClient(0, 10).elements()).isEmpty();
	}

	@Test
	void lePartenaireNeVoitQueSesDemandes() {
		demandes.poser(MOI, CLIENT_A, "Mienne", StatutDemande.NOUVELLE);
		demandes.poser(AUTRE_PARTENAIRE, CLIENT_AUTRE, "Etrangere", StatutDemande.NOUVELLE);
		PageResultat<DemandeVue> page = service.lister(FiltreListe.tout());
		assertThat(page.elements()).extracting(DemandeVue::titre).containsExactly("Mienne");
		assertThat(service.compterEnCoursPartenaire()).isEqualTo(1);
	}

	// ---- demandes à traiter (widget d'accueil)

	@Test
	void aTraiterNeRendQueLesNouvellesEtEnCoursNonAssigneesOuAMoiDeMonPartenaire() {
		demandes.poser(MOI, CLIENT_A, "Libre", StatutDemande.NOUVELLE);
		Demande aMoi = demandes.poser(MOI, null, "A moi", StatutDemande.EN_COURS);
		aMoi.setAssigneUserId(USER);
		Demande aUnAutre = demandes.poser(MOI, null, "A un autre", StatutDemande.EN_COURS);
		aUnAutre.setAssigneUserId(USER + 1);
		demandes.poser(MOI, null, "Terminee", StatutDemande.TERMINEE);
		demandes.poser(MOI, null, "Annulee", StatutDemande.ANNULEE);
		demandes.poser(AUTRE_PARTENAIRE, CLIENT_AUTRE, "Etrangere", StatutDemande.NOUVELLE);
		PageResultat<DemandeVue> page = service.aTraiter(5);
		assertThat(page.elements()).extracting(DemandeVue::titre).containsExactlyInAnyOrder("Libre", "A moi");
		assertThat(page.total()).isEqualTo(2);
	}

	@Test
	void aTraiterBorneLaTailleEtExigeLeDroitLireSansRienLire() {
		for (int i = 0; i < 70; i++) {
			demandes.poser(MOI, null, "T" + i, StatutDemande.NOUVELLE);
		}
		PageResultat<DemandeVue> page = service.aTraiter(1000);
		assertThat(page.elements()).hasSize(50);
		assertThat(page.total()).isEqualTo(70);
		assertThat(service.aTraiter(0).elements()).hasSize(20);
		demandes.lectures.set(0);
		enPartenaire("demandes.creer", "demandes.traiter");
		assertThatThrownBy(() -> service.aTraiter(5)).isInstanceOf(AccesRefuse.class);
		when(identite.courante()).thenThrow(new IllegalStateException("hors requête"));
		assertThatThrownBy(() -> service.aTraiter(5)).isInstanceOf(AccesRefuse.class);
		assertThat(demandes.lectures.get()).isZero();
	}

	// ---- création par le partenaire

	@Test
	void creationParLePartenaireFixeLePartenaireEtLAuteurDepuisLIdentite() {
		DemandeVue v = service.creerParPartenaire(saisie(CLIENT_A, "Imprimante en panne"));
		assertThat(v.reference()).matches("D-\\d{4}-\\d{6}");
		assertThat(v.statut()).isEqualTo(StatutDemande.NOUVELLE);
		assertThat(v.canal()).isEqualTo(CanalDemande.TELEPHONE);
		assertThat(v.type()).isEqualTo("ASSISTANCE");
		assertThat(v.priorite()).isEqualTo(PrioriteDemande.HAUTE);
		assertThat(v.clientSocieteId()).isEqualTo(CLIENT_A);
		assertThat(v.creeParUserId()).isEqualTo(USER);
		Demande d = demandes.lignes.get(0);
		assertThat(d.getPartenaireSocieteId()).isEqualTo(MOI);
		// journal d'audit : message système PRIVE
		assertThat(messages.lignes).hasSize(1);
		assertThat(messages.lignes.get(0).getVisibilite()).isEqualTo(VisibiliteMessage.PRIVE);
		assertThat(messages.lignes.get(0).getAuteurUserId()).isEqualTo(USER);
	}

	@Test
	void creationSansClientEstPermise() {
		assertThat(service.creerParPartenaire(saisie(null, "Appel")).clientSocieteId()).isNull();
	}

	@Test
	void creationPourUnClientDUnAutrePartenaireOuInconnuEstIntrouvableSansEcriture() {
		assertThatThrownBy(() -> service.creerParPartenaire(saisie(CLIENT_AUTRE, "T"))).isInstanceOf(Introuvable.class);
		assertThatThrownBy(() -> service.creerParPartenaire(saisie(12345L, "T"))).isInstanceOf(Introuvable.class);
		assertThat(demandes.ecritures.get()).isZero();
		assertThat(messages.ecritures.get()).isZero();
	}

	@Test
	void seulsLesCanauxTelephoneEtCourrielSontPermisAuPartenaire() {
		for (CanalDemande c : new CanalDemande[] { CanalDemande.ESPACE_CLIENT, CanalDemande.SITE_WEB, null }) {
			assertThatThrownBy(() -> service.creerParPartenaire(
					new CreationPartenaire(null, null, null, null, "AUTRE", "T", "D", c, null)))
				.isInstanceOf(DonneeInvalide.class);
		}
		assertThat(demandes.ecritures.get()).isZero();
		DemandeVue v = service.creerParPartenaire(
				new CreationPartenaire(null, null, null, null, "AUTRE", "T", "D", CanalDemande.COURRIEL, null));
		assertThat(v.canal()).isEqualTo(CanalDemande.COURRIEL);
		assertThat(v.priorite()).isEqualTo(PrioriteDemande.NORMALE);
	}

	@Test
	void typesHorsListeRefuses() {
		for (String t : new String[] { "HACK", "assistance", " ASSISTANCE ", "ASSISTANCE;DROP", "A".repeat(60) }) {
			assertThatThrownBy(() -> service.creerParPartenaire(
					new CreationPartenaire(null, null, null, null, t, "T", "D", CanalDemande.TELEPHONE, null)))
				.isInstanceOf(DonneeInvalide.class);
		}
		assertThat(demandes.ecritures.get()).isZero();
		assertThat(service.creerParPartenaire(
				new CreationPartenaire(null, null, null, null, null, "T", "D", CanalDemande.TELEPHONE, null)).type())
			.isEqualTo("AUTRE");
		for (TypeDemande t : TypeDemande.values()) {
			assertThat(service.creerParPartenaire(new CreationPartenaire(null, null, null, null, t.name(), "T", "D",
					CanalDemande.TELEPHONE, null)).type()).isEqualTo(t.name());
		}
	}

	@Test
	void bornesDeLongueurEtTexteBrut() {
		String d200 = "t".repeat(200);
		String d10000 = "d".repeat(10_000);
		assertThat(service.creerParPartenaire(new CreationPartenaire(null, null, null, null, "AUTRE", d200, d10000,
				CanalDemande.TELEPHONE, null)).titre()).isEqualTo(d200);
		int avant = demandes.lignes.size();
		String[][] mauvais = { { "", "D" }, { "   ", "D" }, { null, "D" }, { "t".repeat(201), "D" }, { "T", "" },
				{ "T", "   " }, { "T", null }, { "T", "d".repeat(10_001) }, { "T\u0000x", "D" }, { "T", "D\u0007x" } };
		for (String[] m : mauvais) {
			assertThatThrownBy(() -> service.creerParPartenaire(new CreationPartenaire(null, null, null, null, "AUTRE",
					m[0], m[1], CanalDemande.TELEPHONE, null))).isInstanceOf(DonneeInvalide.class);
		}
		assertThat(demandes.lignes).hasSize(avant);
	}

	@Test
	void leTitreEstRogneEtLesFinsDeLigneNormalisees() {
		DemandeVue v = service.creerParPartenaire(new CreationPartenaire(null, null, null, null, "AUTRE", "  Titre  ",
				"ligne1\r\nligne2", CanalDemande.TELEPHONE, null));
		assertThat(v.titre()).isEqualTo("Titre");
		assertThat(v.description()).isEqualTo("ligne1\nligne2");
	}

	@Test
	void lesCoordonneesDuDemandeurSontValidees() {
		for (String email : new String[] { "pas-un-email", "a@b", "x".repeat(250) + "@e.org", "a b@e.org" }) {
			assertThatThrownBy(() -> service.creerParPartenaire(new CreationPartenaire(null, "A", email, null, "AUTRE",
					"T", "D", CanalDemande.TELEPHONE, null))).isInstanceOf(DonneeInvalide.class);
		}
		assertThatThrownBy(() -> service.creerParPartenaire(new CreationPartenaire(null, "A", null, "<script>",
				"AUTRE", "T", "D", CanalDemande.TELEPHONE, null))).isInstanceOf(DonneeInvalide.class);
		assertThatThrownBy(() -> service.creerParPartenaire(new CreationPartenaire(null, "n".repeat(201), null, null,
				"AUTRE", "T", "D", CanalDemande.TELEPHONE, null))).isInstanceOf(DonneeInvalide.class);
	}

	@Test
	void lesMessagesDErreurSontNeutresEtNeReprennentJamaisLaSaisie() {
		String piege = "<img src=x onerror=alert(1)>";
		assertThatThrownBy(() -> service.creerParPartenaire(new CreationPartenaire(null, piege,
				"pas-un-email-" + piege, null, "T" + piege, piege, "D", CanalDemande.TELEPHONE, null)))
			.isInstanceOf(DonneeInvalide.class)
			.satisfies(e -> assertThat(e.getMessage()).doesNotContain("<").doesNotContain("onerror"));
		assertThatThrownBy(() -> service.creerParPartenaire(saisie(null, "x".repeat(300))))
			.isInstanceOf(DonneeInvalide.class)
			.satisfies(e -> assertThat(e.getMessage()).doesNotContain("xxx"));
	}

	// ---- création par un client

	@Test
	void creationParUnClientForceLePartenaireDuLienLeClientEtLeCanal() {
		enClient(21L, CLIENT_A, MOI);
		DemandeClientVue v = service.creerParClient(new CreationClient("DEVIS", "Besoin d'un devis", "Détails"));
		Demande d = demandes.lignes.get(0);
		assertThat(d.getPartenaireSocieteId()).isEqualTo(MOI);
		assertThat(d.getClientSocieteId()).isEqualTo(CLIENT_A);
		assertThat(d.getCanal()).isEqualTo(CanalDemande.ESPACE_CLIENT);
		assertThat(d.getStatut()).isEqualTo(StatutDemande.NOUVELLE);
		assertThat(d.getCreeParUserId()).isEqualTo(21L);
		assertThat(d.getPriorite()).isEqualTo(PrioriteDemande.NORMALE);
		assertThat(v.reference()).matches("D-\\d{4}-\\d{6}");
		assertThat(messages.lignes).extracting(Message::getVisibilite).containsOnly(VisibiliteMessage.PRIVE);
	}

	@Test
	void creationParUnClientSansLeDroitClientEstRefusee() {
		when(identite.courante()).thenReturn(new IdentiteCourante(21L, Set.of("CLIENT"), CLIENT_A, 1L, null));
		droits.clear();
		assertThatThrownBy(() -> service.creerParClient(new CreationClient("DEVIS", "T", "D")))
			.isInstanceOf(AccesRefuse.class);
		aucunAcces();
	}

	@Test
	void creationParUnClientSansPartenaireLieEstRefuseeSansEcriture() {
		enClient(21L, CLIENT_A, null);
		assertThatThrownBy(() -> service.creerParClient(new CreationClient("DEVIS", "T", "D")))
			.isInstanceOf(AccesRefuse.class);
		when(annuaire.fiche(CLIENT_A)).thenReturn(Optional.empty());
		assertThatThrownBy(() -> service.creerParClient(new CreationClient("DEVIS", "T", "D")))
			.isInstanceOf(AccesRefuse.class);
		aucunAcces();
	}

	@Test
	void creationParUnClientValideLesValeursFermees() {
		enClient(21L, CLIENT_A, MOI);
		assertThatThrownBy(() -> service.creerParClient(new CreationClient("HACK", "T", "D")))
			.isInstanceOf(DonneeInvalide.class);
		assertThatThrownBy(() -> service.creerParClient(new CreationClient("DEVIS", "", "D")))
			.isInstanceOf(DonneeInvalide.class);
		assertThat(demandes.ecritures.get()).isZero();
	}

	// ---- caractères de format Unicode (bidirectionnalité, largeur nulle, séparateurs de ligne) : refusés

	/** Un représentant de chaque plage interdite dans un champ d'UNE ligne. */
	private static final char[] FORMAT_UNE_LIGNE = { '\u202A', '\u202B', '\u202C', '\u202D', '\u202E', '\u2066',
			'\u2067', '\u2068', '\u2069', '\u200B', '\u200E', '\u200F', '\u2028', '\u2029', '\uFEFF', '\u061C',
			'\u2060', '\u2061', '\u2062', '\u2063', '\u2064' };

	/** La bidirectionnalité est refusée même dans un texte multiligne. */
	private static final char[] BIDI = { '\u202A', '\u202B', '\u202C', '\u202D', '\u202E', '\u2066', '\u2067',
			'\u2068', '\u2069' };

	@Test
	void lesCaracteresDeFormatSontRefusesDansLesChampsDUneLigneParLePartenaire() {
		int avant = demandes.lignes.size();
		for (char c : FORMAT_UNE_LIGNE) {
			String x = "ab" + c + "cd";
			String ou = "U+" + Integer.toHexString(c);
			assertThatThrownBy(() -> service.creerParPartenaire(new CreationPartenaire(null, x, null, null, "AUTRE", "T",
					"D", CanalDemande.TELEPHONE, null))).as("nom " + ou).isInstanceOf(DonneeInvalide.class);
			assertThatThrownBy(() -> service.creerParPartenaire(new CreationPartenaire(null, null, null, null, "AUTRE", x,
					"D", CanalDemande.TELEPHONE, null))).as("titre " + ou).isInstanceOf(DonneeInvalide.class);
			assertThatThrownBy(() -> service.creerParPartenaire(new CreationPartenaire(null, null, "a" + c + "b@example.org",
					null, "AUTRE", "T", "D", CanalDemande.TELEPHONE, null))).as("courriel " + ou)
				.isInstanceOf(DonneeInvalide.class);
			assertThatThrownBy(() -> service.creerParPartenaire(new CreationPartenaire(null, null, null, "01" + c + "02",
					"AUTRE", "T", "D", CanalDemande.TELEPHONE, null))).as("téléphone " + ou)
				.isInstanceOf(DonneeInvalide.class);
		}
		assertThat(demandes.lignes).hasSize(avant);
	}

	@Test
	void lesCaracteresDeFormatSontRefusesDansLeFormulaireWeb() {
		for (char c : FORMAT_UNE_LIGNE) {
			String x = "ab" + c + "cd";
			String ou = "U+" + Integer.toHexString(c);
			assertThatThrownBy(() -> service.creerDepuisWeb(new CreationWeb(x, "v@example.org", null, "AUTRE", "T", "M")))
				.as("nom " + ou).isInstanceOf(DonneeInvalide.class);
			assertThatThrownBy(() -> service.creerDepuisWeb(new CreationWeb("V", "v@example.org", null, "AUTRE", x, "M")))
				.as("titre " + ou).isInstanceOf(DonneeInvalide.class);
			assertThatThrownBy(() -> service.creerDepuisWeb(new CreationWeb("V", "a" + c + "b@example.org", null, "AUTRE",
					"T", "M"))).as("courriel " + ou).isInstanceOf(DonneeInvalide.class);
			assertThatThrownBy(() -> service.creerDepuisWeb(new CreationWeb("V", "v@example.org", "01" + c + "02", "AUTRE",
					"T", "M"))).as("téléphone " + ou).isInstanceOf(DonneeInvalide.class);
		}
		for (char c : BIDI) {
			assertThatThrownBy(() -> service.creerDepuisWeb(new CreationWeb("V", "v@example.org", null, "AUTRE", "T",
					"a" + c + "b"))).as("message U+" + Integer.toHexString(c)).isInstanceOf(DonneeInvalide.class);
		}
		aucunAcces();
	}

	@Test
	void lesLiaisonsDeLargeurNulleNecessairesAuxEcrituresSontAcceptees() {
		// U+200C (demi-espace persan) et U+200D (liaison indienne) ne sont plus refusés
		DemandeVue v = service.creerParPartenaire(new CreationPartenaire(null, "می\u200Cخواهم", null, null, "AUTRE",
				"क\u094D\u200Dष", "D", CanalDemande.TELEPHONE, null));
		assertThat(v.demandeurNom()).contains("\u200C");
		assertThat(v.titre()).contains("\u200D");
	}

	@Test
	void lErreurSurUnCaractereDeFormatEstNeutreEtLaBidirectionnaliteEstRefuseeDansLesTextesLongs() {
		assertThatThrownBy(() -> service.creerParPartenaire(new CreationPartenaire(null, "a\u202Eb", null, null, "AUTRE",
				"T", "D", CanalDemande.TELEPHONE, null))).hasMessage("Nom : caractères non autorisés.");
		long id = creerDemande(CLIENT_A);
		int avant = messages.lignes.size();
		for (char c : BIDI) {
			String x = "ligne 1\nligne " + c + "2";
			assertThatThrownBy(() -> service.creerParPartenaire(new CreationPartenaire(null, null, null, null, "AUTRE",
					"T", x, CanalDemande.TELEPHONE, null))).as("description U+" + Integer.toHexString(c))
				.isInstanceOf(DonneeInvalide.class);
			assertThatThrownBy(() -> service.ajouterMessagePartenaire(id, VisibiliteMessage.PUBLIC, x))
				.as("message U+" + Integer.toHexString(c)).isInstanceOf(DonneeInvalide.class);
		}
		assertThat(messages.lignes).hasSize(avant);
		// un texte ordinaire multiligne, accentué, reste accepté
		service.ajouterMessagePartenaire(id, VisibiliteMessage.PUBLIC, "Bonjour,\nçà et là — été\t!");
	}

	// ---- borne du message du formulaire public (5 000, comptée après normalisation et rognage)

	@Test
	void leMessageWebEstBorneACinqMilleCaracteresApresNormalisation() {
		service.creerDepuisWeb(new CreationWeb("V", "v@example.org", null, "AUTRE", "T", "m".repeat(5000)));
		// 6 000 caractères bruts, 4 000 après normalisation des fins de ligne : accepté
		service.creerDepuisWeb(new CreationWeb("V", "v@example.org", null, "AUTRE", "T", "x\r\n".repeat(2000)));
		// les blancs de bord ne comptent pas
		service.creerDepuisWeb(new CreationWeb("V", "v@example.org", null, "AUTRE", "T", "  " + "m".repeat(5000) + "  "));
		int avant = demandes.lignes.size();
		assertThat(avant).isEqualTo(3);
		assertThatThrownBy(() -> service.creerDepuisWeb(new CreationWeb("V", "v@example.org", null, "AUTRE", "T",
				"m".repeat(5001)))).isInstanceOf(DonneeInvalide.class).hasMessageContaining("5000");
		assertThat(demandes.lignes).hasSize(avant);
		// la description saisie par le partenaire garde sa borne de 10 000
		service.creerParPartenaire(new CreationPartenaire(null, null, null, null, "AUTRE", "T", "d".repeat(10_000),
				CanalDemande.TELEPHONE, null));
	}

	// ---- journal : création par un autre plugin

	@Test
	void laCreationViaLeContratEstDistingueeDansLeJournal() {
		DemandeVue manuelle = service.creerParPartenaire(saisie(CLIENT_A, "Manuelle"));
		DemandeVue viaContrat = service.creerParPartenaire(saisie(CLIENT_A, "Contrat"), true);
		assertThat(journalDe(manuelle.id())).doesNotContain("via contrat");
		assertThat(journalDe(viaContrat.id())).contains("via contrat").contains("canal TELEPHONE");
	}

	private String journalDe(Long demandeId) {
		return messages.lignes.stream()
			.filter(m -> m.getDemandeId().equals(demandeId))
			.map(Message::getContenu)
			.collect(java.util.stream.Collectors.joining("|"));
	}

	// ---- clients proposés (listes de choix du partenaire) : réservés au droit clients.lire ou demandes.traiter

	@Test
	void lesClientsProposesExigentLeDroitClientsLireOuTraiter() {
		when(annuaire.clientsDuPartenaire(MOI)).thenReturn(List.of(
				new ClientResume(CLIENT_A, null, null, "PARTENAIRE", "Acme"), new ClientResume(CLIENT_B, null, null, "PARTENAIRE", null)));
		// demandes.lire et demandes.creer seuls : liste vide, l'annuaire n'est pas même interrogé
		enPartenaire("demandes.lire", "demandes.creer");
		assertThat(service.clientsProposes()).isEmpty();
		org.mockito.Mockito.verify(annuaire, never()).clientsDuPartenaire(anyLong());
		// clients.lire
		enPartenaire("demandes.lire", "clients.lire");
		assertThat(service.clientsProposes()).extracting(DemandeService.ClientPropose::societeId)
			.containsExactly(CLIENT_A, CLIENT_B);
		assertThat(service.clientsProposes().get(0).nom()).isEqualTo("Acme");
		// demandes.traiter (choix de rattachement)
		enPartenaire("demandes.lire", "demandes.traiter");
		assertThat(service.clientsProposes()).hasSize(2);
	}

	@Test
	void lesClientsProposesSontVidesSansIdentiteOuSiLAnnuaireRefuse() {
		when(identite.courante()).thenThrow(new IllegalStateException("hors requête"));
		assertThat(service.clientsProposes()).isEmpty();
		org.mockito.Mockito.reset(identite);
		enPartenaire("demandes.lire", "clients.lire");
		when(annuaire.clientsDuPartenaire(MOI)).thenThrow(new SecurityException("refus"));
		assertThat(service.clientsProposes()).isEmpty();
		org.mockito.Mockito.doReturn(null).when(annuaire).clientsDuPartenaire(MOI);
		assertThat(service.clientsProposes()).isEmpty();
	}

	// ---- création web

	@Test
	void creationWebSansIdentiteAuNomDuPartenairePrincipal() {
		String reference = service.creerDepuisWeb(
				new CreationWeb("Visiteur", "v@example.org", null, "ASSISTANCE", "Bonjour", "Mon message"));
		assertThat(reference).matches("D-\\d{4}-\\d{6}");
		Demande d = demandes.lignes.get(0);
		assertThat(d.getReference()).isEqualTo(reference);
		assertThat(d.getPartenaireSocieteId()).isEqualTo(MOI);
		assertThat(d.getCanal()).isEqualTo(CanalDemande.SITE_WEB);
		assertThat(d.getStatut()).isEqualTo(StatutDemande.NOUVELLE);
		assertThat(d.getClientSocieteId()).isNull();
		assertThat(d.getCreeParUserId()).isNull();
		assertThat(d.getDemandeurNom()).isEqualTo("Visiteur");
		assertThat(d.getDemandeurEmail()).isEqualTo("v@example.org");
		assertThat(d.getDescription()).isEqualTo("Mon message");
		verifyNoInteractions(identite);
		verify(annuaire, never()).autorise(anyLong(), anyLong(), anyString());
	}

	@Test
	void creationWebSansPartenairePrincipalEstIndisponibleSansEcriture() {
		CreationWeb ok = new CreationWeb("V", "v@example.org", null, "AUTRE", "T", "M");
		when(principal.societeId()).thenReturn(Optional.empty());
		assertThatThrownBy(() -> service.creerDepuisWeb(ok)).isInstanceOf(ServiceIndisponible.class);
		when(principal.societeId()).thenThrow(new IllegalStateException("inconnu"));
		assertThatThrownBy(() -> service.creerDepuisWeb(ok)).isInstanceOf(ServiceIndisponible.class);
		org.mockito.Mockito.doReturn(null).when(principal).societeId();
		assertThatThrownBy(() -> service.creerDepuisWeb(ok)).isInstanceOf(ServiceIndisponible.class);
		aucunAcces();
	}

	@Test
	void creationWebValidationStricteSansEcriture() {
		CreationWeb[] mauvaises = { new CreationWeb("", "v@example.org", null, "AUTRE", "T", "M"),
				new CreationWeb("V", "", null, "AUTRE", "T", "M"),
				new CreationWeb("V", "pas-un-email", null, "AUTRE", "T", "M"),
				new CreationWeb("V", "v@example.org", null, "HACK", "T", "M"),
				new CreationWeb("V", "v@example.org", null, "AUTRE", "", "M"),
				new CreationWeb("V", "v@example.org", null, "AUTRE", "t".repeat(201), "M"),
				new CreationWeb("V", "v@example.org", null, "AUTRE", "T", ""),
				new CreationWeb("V", "v@example.org", null, "AUTRE", "T", "m".repeat(10_001)),
				new CreationWeb("V", "v@example.org", "<b>", "AUTRE", "T", "M"), null };
		for (CreationWeb c : mauvaises) {
			assertThatThrownBy(() -> service.creerDepuisWeb(c)).isInstanceOf(DonneeInvalide.class);
		}
		aucunAcces();
	}

	@Test
	void creationWebAvecTypeAbsentPrendAutre() {
		service.creerDepuisWeb(new CreationWeb("V", "v@example.org", null, null, "T", "M"));
		assertThat(demandes.lignes.get(0).getType()).isEqualTo("AUTRE");
	}

	// ---- limiteur

	@Test
	void leLimiteurBorneLesCreationsParUtilisateurConnecte() {
		DemandeService limite = nouveauService(new LimiteurCreations(Clock.systemUTC(), 2, 100));
		limite.creerParPartenaire(saisie(null, "1"));
		limite.creerParPartenaire(saisie(null, "2"));
		assertThatThrownBy(() -> limite.creerParPartenaire(saisie(null, "3"))).isInstanceOf(DonneeInvalide.class);
		assertThat(demandes.lignes).hasSize(2);
		// la création par un client passe par le même limiteur, sur SON utilisateur
		enClient(21L, CLIENT_A, MOI);
		limite.creerParClient(new CreationClient("AUTRE", "c1", "d"));
		assertThat(demandes.lignes).hasSize(3);
	}

	@Test
	void uneSaisieInvalideNeConsommePasLeQuota() {
		DemandeService limite = nouveauService(new LimiteurCreations(Clock.systemUTC(), 1, 100));
		assertThatThrownBy(() -> limite.creerParPartenaire(saisie(null, ""))).isInstanceOf(DonneeInvalide.class);
		limite.creerParPartenaire(saisie(null, "ok"));
		assertThat(demandes.lignes).hasSize(1);
	}

	// ---- transitions

	@Test
	void lesTransitionsDeStatutSontLibresEtReouvrirEstPossible() {
		long id = creerDemande(CLIENT_A);
		for (StatutDemande s : new StatutDemande[] { StatutDemande.TERMINEE, StatutDemande.EN_COURS,
				StatutDemande.ANNULEE, StatutDemande.NOUVELLE, StatutDemande.TERMINEE, StatutDemande.NOUVELLE }) {
			assertThat(service.changerStatut(id, s).statut()).isEqualTo(s);
		}
	}

	@Test
	void chaqueChangementDeStatutAjouteUnMessageSystemePrive() {
		long id = creerDemande(CLIENT_A);
		int avant = messages.lignes.size();
		service.changerStatut(id, StatutDemande.EN_COURS);
		assertThat(messages.lignes).hasSize(avant + 1);
		Message m = messages.lignes.get(avant);
		assertThat(m.getVisibilite()).isEqualTo(VisibiliteMessage.PRIVE);
		assertThat(m.getAuteurUserId()).isEqualTo(USER);
		assertThat(m.getContenu()).contains("NOUVELLE").contains("EN_COURS");
	}

	@Test
	void unStatutNullOuIdentiqueNeChangeRien() {
		long id = creerDemande(CLIENT_A);
		int avant = messages.lignes.size();
		assertThatThrownBy(() -> service.changerStatut(id, null)).isInstanceOf(DonneeInvalide.class);
		service.changerStatut(id, StatutDemande.NOUVELLE);
		assertThat(messages.lignes).hasSize(avant);
	}

	@Test
	void changerPrioriteEtTypeValidentLeursValeurs() {
		long id = creerDemande(CLIENT_A);
		assertThat(service.changerPriorite(id, PrioriteDemande.URGENTE).priorite()).isEqualTo(PrioriteDemande.URGENTE);
		assertThat(service.changerType(id, "INTERVENTION").type()).isEqualTo("INTERVENTION");
		assertThatThrownBy(() -> service.changerPriorite(id, null)).isInstanceOf(DonneeInvalide.class);
		assertThatThrownBy(() -> service.changerType(id, "HACK")).isInstanceOf(DonneeInvalide.class);
		assertThatThrownBy(() -> service.changerType(id, null)).isInstanceOf(DonneeInvalide.class);
		assertThat(demandes.lignes.get(0).getType()).isEqualTo("INTERVENTION");
	}

	@Test
	void rattacherUnClientVerifieLeRattachementEtLaisseUneTrace() {
		long id = creerDemande(null);
		int avant = messages.lignes.size();
		assertThat(service.rattacherClient(id, CLIENT_A).clientSocieteId()).isEqualTo(CLIENT_A);
		assertThat(messages.lignes).hasSize(avant + 1);
		assertThat(messages.lignes.get(avant).getVisibilite()).isEqualTo(VisibiliteMessage.PRIVE);
		// client d'un autre partenaire / inconnu / nul : refusé, demande inchangée
		assertThatThrownBy(() -> service.rattacherClient(id, CLIENT_AUTRE)).isInstanceOf(Introuvable.class);
		assertThatThrownBy(() -> service.rattacherClient(id, 4242L)).isInstanceOf(Introuvable.class);
		assertThatThrownBy(() -> service.rattacherClient(id, null)).isInstanceOf(Introuvable.class);
		assertThat(demandes.lignes.get(0).getClientSocieteId()).isEqualTo(CLIENT_A);
		assertThat(messages.lignes).hasSize(avant + 1);
	}

	@Test
	void priseEnChargeEtLiberation() {
		long id = creerDemande(CLIENT_A);
		int avant = messages.lignes.size();
		assertThat(service.sePrendreEnCharge(id).assigneUserId()).isEqualTo(USER);
		assertThat(messages.lignes).hasSize(avant + 1);
		assertThat(messages.lignes.get(avant).getVisibilite()).isEqualTo(VisibiliteMessage.PRIVE);
		assertThat(service.seLiberer(id).assigneUserId()).isNull();
		assertThat(messages.lignes).hasSize(avant + 2);
	}

	@Test
	void onNeLiberePasLaDemandeDUnAutre() {
		long id = creerDemande(CLIENT_A);
		demandes.lignes.get(0).setAssigneUserId(77L);
		assertThatThrownBy(() -> service.seLiberer(id)).isInstanceOf(DonneeInvalide.class);
		assertThat(demandes.lignes.get(0).getAssigneUserId()).isEqualTo(77L);
		// mais un traitant peut reprendre la main
		assertThat(service.sePrendreEnCharge(id).assigneUserId()).isEqualTo(USER);
	}

	// ---- messages

	@Test
	void lePartenaireEcritEnPublicAvecLireEtEnPriveSeulementAvecTraiter() {
		long id = creerDemande(CLIENT_A);
		enPartenaire("demandes.lire");
		service.ajouterMessagePartenaire(id, VisibiliteMessage.PUBLIC, "Bonjour");
		int avant = messages.ecritures.get();
		assertThatThrownBy(() -> service.ajouterMessagePartenaire(id, VisibiliteMessage.PRIVE, "Note interne"))
			.isInstanceOf(AccesRefuse.class);
		assertThat(messages.ecritures.get()).isEqualTo(avant);
		enPartenaire("demandes.lire", "demandes.traiter");
		service.ajouterMessagePartenaire(id, VisibiliteMessage.PRIVE, "Note interne");
		assertThat(messages.lignes).extracting(Message::getContenu).contains("Bonjour", "Note interne");
	}

	@Test
	void unClientNePeutPasEcrireEnPriveSansAucuneLecture() {
		Demande d = demandes.poser(MOI, CLIENT_A, "Sienne", StatutDemande.EN_COURS);
		enClient(21L, CLIENT_A, MOI);
		assertThatThrownBy(() -> service.ajouterMessagePartenaire(d.getId(), VisibiliteMessage.PRIVE, "secret"))
			.isInstanceOf(AccesRefuse.class);
		assertThat(messages.ecritures.get()).isZero();
		assertThat(demandes.lectures.get()).isZero();
	}

	@Test
	void unClientEcritEnPublicSurSaDemande() {
		Demande d = demandes.poser(MOI, CLIENT_A, "Sienne", StatutDemande.EN_COURS);
		enClient(21L, CLIENT_A, MOI);
		service.ajouterMessageClient(d.getId(), "Merci");
		assertThat(messages.lignes).hasSize(1);
		assertThat(messages.lignes.get(0).getVisibilite()).isEqualTo(VisibiliteMessage.PUBLIC);
		assertThat(messages.lignes.get(0).getAuteurUserId()).isEqualTo(21L);
		assertThat(d.getStatut()).isEqualTo(StatutDemande.EN_COURS);
	}

	@Test
	void uneReponseDuClientSurTermineeLaRemetEnCours() {
		Demande d = demandes.poser(MOI, CLIENT_A, "Sienne", StatutDemande.TERMINEE);
		enClient(21L, CLIENT_A, MOI);
		service.ajouterMessageClient(d.getId(), "Ce n'est pas résolu");
		assertThat(d.getStatut()).isEqualTo(StatutDemande.EN_COURS);
		// la réouverture est tracée par un message système PRIVE
		assertThat(messages.lignes).hasSize(2);
		assertThat(messages.lignes.stream().filter(m -> m.getVisibilite() == VisibiliteMessage.PRIVE).count())
			.isEqualTo(1);
	}

	@Test
	void uneReponseDuPartenaireSurTermineeNeChangePasLeStatut() {
		Demande d = demandes.poser(MOI, CLIENT_A, "X", StatutDemande.TERMINEE);
		service.ajouterMessagePartenaire(d.getId(), VisibiliteMessage.PUBLIC, "Pour info");
		assertThat(d.getStatut()).isEqualTo(StatutDemande.TERMINEE);
	}

	@Test
	void aucunMessageSurUneDemandeAnnulee() {
		Demande d = demandes.poser(MOI, CLIENT_A, "X", StatutDemande.ANNULEE);
		assertThatThrownBy(() -> service.ajouterMessagePartenaire(d.getId(), VisibiliteMessage.PUBLIC, "x"))
			.isInstanceOf(DonneeInvalide.class);
		assertThatThrownBy(() -> service.ajouterMessagePartenaire(d.getId(), VisibiliteMessage.PRIVE, "x"))
			.isInstanceOf(DonneeInvalide.class);
		enClient(21L, CLIENT_A, MOI);
		assertThatThrownBy(() -> service.ajouterMessageClient(d.getId(), "x"))
			.isInstanceOf(DonneeInvalide.class);
		assertThat(messages.ecritures.get()).isZero();
		assertThat(d.getStatut()).isEqualTo(StatutDemande.ANNULEE);
	}

	@Test
	void bornesDesMessages() {
		long id = creerDemande(CLIENT_A);
		int avant = messages.lignes.size();
		service.ajouterMessagePartenaire(id, VisibiliteMessage.PUBLIC, "m".repeat(5000));
		assertThat(messages.lignes).hasSize(avant + 1);
		for (String mauvais : new String[] { "", "   ", null, "m".repeat(5001), "a\u0000b", "a\u001Bb" }) {
			assertThatThrownBy(() -> service.ajouterMessagePartenaire(id, VisibiliteMessage.PUBLIC, mauvais))
				.isInstanceOf(DonneeInvalide.class);
		}
		assertThatThrownBy(() -> service.ajouterMessagePartenaire(id, null, "x")).isInstanceOf(DonneeInvalide.class);
		assertThat(messages.lignes).hasSize(avant + 1);
	}

	@Test
	void leMessageEstRogneEtLesFinsDeLigneNormalisees() {
		long id = creerDemande(CLIENT_A);
		service.ajouterMessagePartenaire(id, VisibiliteMessage.PUBLIC, "  a\r\nb  ");
		assertThat(messages.lignes.get(messages.lignes.size() - 1).getContenu()).isEqualTo("a\nb");
	}

	@Test
	void leCinqCentUniemeMessageEstRefuse() {
		Demande d = demandes.poser(MOI, CLIENT_A, "X", StatutDemande.EN_COURS);
		for (int i = 0; i < 499; i++) {
			messages.poser(d.getId(), VisibiliteMessage.PUBLIC, "m" + i);
		}
		service.ajouterMessagePartenaire(d.getId(), VisibiliteMessage.PUBLIC, "le 500e");
		assertThat(messages.lignes).hasSize(500);
		assertThatThrownBy(() -> service.ajouterMessagePartenaire(d.getId(), VisibiliteMessage.PUBLIC, "le 501e"))
			.isInstanceOf(DonneeInvalide.class);
		enClient(21L, CLIENT_A, MOI);
		assertThatThrownBy(() -> service.ajouterMessageClient(d.getId(), "le 501e"))
			.isInstanceOf(DonneeInvalide.class);
		assertThat(messages.lignes).hasSize(500);
	}

	@Test
	void leCompteDeMessagesEstParDemande() {
		Demande pleine = demandes.poser(MOI, CLIENT_A, "Pleine", StatutDemande.EN_COURS);
		Demande autre = demandes.poser(MOI, CLIENT_A, "Autre", StatutDemande.EN_COURS);
		for (int i = 0; i < 500; i++) {
			messages.poser(pleine.getId(), VisibiliteMessage.PUBLIC, "m" + i);
		}
		service.ajouterMessagePartenaire(autre.getId(), VisibiliteMessage.PUBLIC, "ok");
		assertThat(messages.lignes).hasSize(501);
	}

	// ---- deux capacités : société à la fois cliente d'un partenaire parent et partenaire de ses propres clients

	private static final long DOUBLE_USER = 40L;

	private static final long DOUBLE_SOCIETE = 50L;

	private static final long SOUS_CLIENT = 60L;

	private void enDoubleCapacite(String... droitsPartenaire) {
		droits.clear();
		droits.add(DOUBLE_USER + ":" + DOUBLE_SOCIETE + ":demandes.client");
		for (String d : droitsPartenaire) {
			droits.add(DOUBLE_USER + ":" + DOUBLE_SOCIETE + ":" + d);
		}
		// Elle est cliente du partenaire MOI (5) et partenaire de SOUS_CLIENT.
		when(annuaire.fiche(DOUBLE_SOCIETE)).thenReturn(Optional.of(fiche(DOUBLE_SOCIETE, MOI)));
		when(annuaire.fiche(SOUS_CLIENT)).thenReturn(Optional.of(fiche(SOUS_CLIENT, DOUBLE_SOCIETE)));
		when(identite.courante())
			.thenReturn(new IdentiteCourante(DOUBLE_USER, Set.of("PARTENAIRE"), DOUBLE_SOCIETE, 1L, null));
	}

	@Test
	void uneSocieteADeuxCapacitesRepondEnClientPuisEnPartenaireChacuneSurSaDemande() {
		Demande chezLeParent = demandes.poser(MOI, DOUBLE_SOCIETE, "Chez mon partenaire", StatutDemande.EN_COURS);
		Demande chezMesClients = demandes.poser(DOUBLE_SOCIETE, SOUS_CLIENT, "Chez moi", StatutDemande.EN_COURS);
		enDoubleCapacite("demandes.lire");

		// Chemin client : réponse sur SA demande auprès du partenaire parent.
		service.ajouterMessageClient(chezLeParent.getId(), "Je suis cliente");
		// Chemin partenaire : réponse publique sur la demande de l'un de SES clients.
		service.ajouterMessagePartenaire(chezMesClients.getId(), VisibiliteMessage.PUBLIC, "Je suis partenaire");

		assertThat(messages.lignes).extracting(Message::getContenu).containsExactly("Je suis cliente",
				"Je suis partenaire");
		assertThat(messages.lignes).extracting(Message::getDemandeId).containsExactly(chezLeParent.getId(),
				chezMesClients.getId());
	}

	@Test
	void chaqueCheminResteBorneASaPortee() {
		Demande chezLeParent = demandes.poser(MOI, DOUBLE_SOCIETE, "Chez mon partenaire", StatutDemande.EN_COURS);
		Demande chezMesClients = demandes.poser(DOUBLE_SOCIETE, SOUS_CLIENT, "Chez moi", StatutDemande.EN_COURS);
		enDoubleCapacite("demandes.lire");
		// Le chemin partenaire ne voit pas la demande où elle est cliente ; le chemin client ne voit pas la sienne en tant que partenaire.
		assertThatThrownBy(() -> service.ajouterMessagePartenaire(chezLeParent.getId(), VisibiliteMessage.PUBLIC, "x"))
			.isInstanceOf(Introuvable.class);
		assertThatThrownBy(() -> service.ajouterMessageClient(chezMesClients.getId(), "x"))
			.isInstanceOf(Introuvable.class);
		// Le privé reste réservé au droit traiter, même pour ce partenaire.
		assertThatThrownBy(
				() -> service.ajouterMessagePartenaire(chezMesClients.getId(), VisibiliteMessage.PRIVE, "note"))
			.isInstanceOf(AccesRefuse.class);
		assertThat(messages.ecritures.get()).isZero();
	}

	@Test
	void leCheminClientExigeLeDroitClientEtLeCheminPartenaireLeDroitPartenaire() {
		Demande d = demandes.poser(MOI, CLIENT_A, "X", StatutDemande.EN_COURS);
		enPartenaire("demandes.lire", "demandes.traiter");
		assertThatThrownBy(() -> service.ajouterMessageClient(d.getId(), "x")).isInstanceOf(AccesRefuse.class);
		enClient(21L, CLIENT_A, MOI);
		assertThatThrownBy(() -> service.ajouterMessagePartenaire(d.getId(), VisibiliteMessage.PUBLIC, "x"))
			.isInstanceOf(AccesRefuse.class);
		assertThat(messages.ecritures.get()).isZero();
	}

	@Test
	void leCheminClientNAUneAucuneVisibiliteEtEcritToujoursEnPublic() throws Exception {
		assertThat(Arrays.asList(DemandeService.class.getMethod("ajouterMessageClient", Long.class, String.class)
			.getParameterTypes())).doesNotContain(VisibiliteMessage.class);
		Demande d = demandes.poser(MOI, CLIENT_A, "Sienne", StatutDemande.EN_COURS);
		enClient(21L, CLIENT_A, MOI);
		service.ajouterMessageClient(d.getId(), "Merci");
		assertThat(messages.lignes.get(0).getVisibilite()).isEqualTo(VisibiliteMessage.PUBLIC);
	}

	// ---- discussion : décision 5 (demande sans client) et libellés d'auteur

	@Test
	void lePartenaireNePeutPasRepondreEnPublicTantQueLaDemandeNAPasDeClient() {
		long id = creerDemande(null);
		int avant = messages.lignes.size();
		assertThatThrownBy(() -> service.ajouterMessagePartenaire(id, VisibiliteMessage.PUBLIC, "Bonjour ?"))
			.isInstanceOf(DonneeInvalide.class);
		assertThat(messages.lignes).hasSize(avant);
		// Seul le privé est proposé ; une fois la demande rattachée, le public l'est aussi.
		service.ajouterMessagePartenaire(id, VisibiliteMessage.PRIVE, "Note");
		service.rattacherClient(id, CLIENT_A);
		service.ajouterMessagePartenaire(id, VisibiliteMessage.PUBLIC, "Bonjour");
		assertThat(messages.lignes).extracting(Message::getContenu).contains("Note", "Bonjour");
	}

	@Test
	void lAuteurEstUnLibelleConstantDeRoleJamaisUneDonneeDIdentite() {
		long id = creerDemande(CLIENT_A);
		service.ajouterMessagePartenaire(id, VisibiliteMessage.PUBLIC, "du partenaire");
		enClient(21L, CLIENT_A, MOI);
		service.ajouterMessageClient(id, "du client");
		assertThat(messages.lignes).filteredOn(m -> m.getContenu().equals("du partenaire"))
			.extracting(Message::getAuteurNom).containsExactly("Partenaire");
		assertThat(messages.lignes).filteredOn(m -> m.getContenu().equals("du client"))
			.extracting(Message::getAuteurNom).containsExactly("Client");
		assertThat(messages.lignes).filteredOn(m -> !m.getContenu().equals("du client")
				&& m.getVisibilite() == VisibiliteMessage.PRIVE).extracting(Message::getAuteurNom)
			.containsOnly("Système");
		// Le client voit le libellé du rôle, pas un nom.
		assertThat(service.detailClient(id).messages()).extracting(MessageClientVue::auteurNom)
			.containsExactly("Partenaire", "Client");
	}

	// ---- plafonds de messages (comptage par requête, jamais par chargement)

	@Test
	void lePlafondDe500NeCompteQueLesMessagesHorsJournalEtNeLitAucunMessage() {
		Demande d = demandes.poser(MOI, CLIENT_A, "X", StatutDemande.EN_COURS);
		for (int i = 0; i < 499; i++) {
			messages.poser(d.getId(), VisibiliteMessage.PUBLIC, "m" + i);
		}
		for (int i = 0; i < 300; i++) {
			messages.poserSysteme(d.getId()); // le journal ne compte pas dans les 500
		}
		service.ajouterMessagePartenaire(d.getId(), VisibiliteMessage.PUBLIC, "le 500e");
		assertThatThrownBy(() -> service.ajouterMessagePartenaire(d.getId(), VisibiliteMessage.PUBLIC, "le 501e"))
			.isInstanceOf(DonneeInvalide.class);
		assertThat(messages.lecturesPartenaire.get()).as("aucun chargement de messages").isZero();
		assertThat(messages.lecturesPubliques.get()).isZero();
	}

	@Test
	void leCheminClientNeLitJamaisLesMessagesPrivesMemePourLePlafond() {
		Demande d = demandes.poser(MOI, CLIENT_A, "X", StatutDemande.TERMINEE);
		messages.poser(d.getId(), VisibiliteMessage.PRIVE, "NOTE");
		enClient(21L, CLIENT_A, MOI);
		service.ajouterMessageClient(d.getId(), "Réponse");
		assertThat(messages.lecturesPartenaire.get()).isZero();
		assertThat(messages.lecturesPubliques.get()).isZero();
	}

	/** Capture les WARN du service (aucune doublure d'enregistreur : le vrai Logger du service). */
	private static final class CaptureJournal extends java.util.logging.Handler {

		final List<String> messages = new ArrayList<>();

		@Override
		public void publish(java.util.logging.LogRecord r) {
			if (r.getLevel() == java.util.logging.Level.WARNING) {
				messages.add(r.getMessage());
			}
		}

		@Override
		public void flush() {
		}

		@Override
		public void close() {
		}

	}

	private CaptureJournal capter() {
		CaptureJournal c = new CaptureJournal();
		java.util.logging.Logger.getLogger(DemandeService.class.getName()).addHandler(c);
		return c;
	}

	private void cesserDeCapter(CaptureJournal c) {
		java.util.logging.Logger.getLogger(DemandeService.class.getName()).removeHandler(c);
	}

	@Test
	void journalSatureUneSeuleEntreeDeSaturationUnWarnParActionEtLActionReussit() {
		Demande d = demandes.poser(MOI, CLIENT_A, "X", StatutDemande.NOUVELLE);
		for (int i = 0; i < 1990; i++) {
			messages.poserSysteme(d.getId());
		}
		for (int i = 0; i < 9; i++) {
			messages.poser(d.getId(), VisibiliteMessage.PUBLIC, "m" + i);
		}
		CaptureJournal capture = capter();
		try {
			// 1999 messages : le journal écrit le 2000e
			service.changerStatut(d.getId(), StatutDemande.EN_COURS);
			assertThat(messages.lignes).hasSize(2000);
			assertThat(capture.messages).isEmpty();
			// saturé : l'action réussit, UNE entrée « journal saturé » (au-delà du plafond d'une ligne), un WARN
			assertThat(service.changerStatut(d.getId(), StatutDemande.TERMINEE).statut())
				.isEqualTo(StatutDemande.TERMINEE);
			assertThat(messages.lignes).hasSize(2001);
			assertThat(messages.compterJournalSature(d.getId())).isEqualTo(1);
			assertThat(capture.messages).hasSize(1);
			// actions suivantes : acceptées, jamais une seconde entrée, un WARN chacune
			assertThat(service.sePrendreEnCharge(d.getId()).assigneUserId()).isEqualTo(USER);
			service.rattacherClient(d.getId(), CLIENT_B);
			assertThat(messages.lignes).hasSize(2001);
			assertThat(messages.compterJournalSature(d.getId())).isEqualTo(1);
			assertThat(capture.messages).hasSize(3);
			// message neutre : l'identifiant de la demande, aucun texte saisi
			assertThat(capture.messages.get(0)).isEqualTo("demande " + d.getId()
					+ " : action non journalisée (journal saturé)");
			// et plus aucun message de discussion
			assertThatThrownBy(() -> service.ajouterMessagePartenaire(d.getId(), VisibiliteMessage.PRIVE, "n"))
				.isInstanceOf(DonneeInvalide.class);
			assertThat(messages.lignes).hasSize(2001);
		}
		finally {
			cesserDeCapter(capture);
		}
	}

	@Test
	void lEntreeDeSaturationEstEcriteUneSeuleFoisMemeSiLeJournalEstDejaSature() {
		Demande d = demandes.poser(MOI, CLIENT_A, "X", StatutDemande.NOUVELLE);
		for (int i = 0; i < 2000; i++) {
			messages.poserSysteme(d.getId());
		}
		messages.poserSysteme(d.getId()); // total 2001 sans entrée de saturation
		service.changerStatut(d.getId(), StatutDemande.EN_COURS);
		service.changerStatut(d.getId(), StatutDemande.TERMINEE);
		assertThat(messages.compterJournalSature(d.getId())).isEqualTo(1);
	}

	// ---- actions sans changement : aucun écrit, aucun journal

	@Test
	void rejouerLaMemeActionNeFaitPasCroitreLeJournal() {
		long id = creerDemande(null);
		service.changerStatut(id, StatutDemande.EN_COURS);
		service.changerPriorite(id, PrioriteDemande.URGENTE);
		service.changerType(id, "DEVIS");
		service.sePrendreEnCharge(id);
		service.rattacherClient(id, CLIENT_A);
		int messagesApres = messages.lignes.size();
		int ecrituresApres = demandes.ecritures.get();
		int flushsApres = demandes.flushs.get();
		for (int i = 0; i < 5; i++) {
			service.changerStatut(id, StatutDemande.EN_COURS);
			service.changerPriorite(id, PrioriteDemande.URGENTE);
			service.changerType(id, "DEVIS");
			service.sePrendreEnCharge(id);
			service.rattacherClient(id, CLIENT_A);
		}
		assertThat(messages.lignes).hasSize(messagesApres);
		assertThat(demandes.ecritures.get()).isEqualTo(ecrituresApres);
		assertThat(demandes.flushs.get()).isEqualTo(flushsApres);
	}

	@Test
	void seLibererSansEtreAssigneEstUnNoOp() {
		long id = creerDemande(CLIENT_A);
		int messagesAvant = messages.lignes.size();
		int ecrituresAvant = demandes.ecritures.get();
		assertThat(service.seLiberer(id).assigneUserId()).isNull();
		assertThat(messages.lignes).hasSize(messagesAvant);
		assertThat(demandes.ecritures.get()).isEqualTo(ecrituresAvant);
	}

	@Test
	void unNoOpNeContourneJamaisLesGardes() {
		long id = creerDemande(null);
		// même client : le rattachement est vérifié AVANT le no-op
		service.rattacherClient(id, CLIENT_A);
		when(annuaire.fiche(CLIENT_A)).thenReturn(Optional.of(fiche(CLIENT_A, AUTRE_PARTENAIRE)));
		assertThatThrownBy(() -> service.rattacherClient(id, CLIENT_A)).isInstanceOf(Introuvable.class);
		// sans droit traiter, même une action sans effet est refusée
		enPartenaire("demandes.lire");
		assertThatThrownBy(() -> service.changerStatut(id, StatutDemande.NOUVELLE)).isInstanceOf(AccesRefuse.class);
	}

	// ---- atomicité message / état

	@Test
	void uneAnnulationValideePendantUneReponseClientSurEnCoursNeConserveAucunMessage() {
		Demande d = demandes.poser(MOI, CLIENT_A, "X", StatutDemande.EN_COURS);
		enClient(21L, CLIENT_A, MOI);
		demandes.conflitAuFlush = () -> d.setStatut(StatutDemande.ANNULEE);
		assertThatThrownBy(() -> service.ajouterMessageClient(d.getId(), "Bonjour"))
			.isInstanceOf(DonneeInvalide.class)
			.hasMessageContaining("réessayez");
		assertThat(messages.lignes).isEmpty();
		assertThat(d.getStatut()).isEqualTo(StatutDemande.ANNULEE);
	}

	@Test
	void uneAnnulationValideePendantUneReponsePartenaireNeConserveAucunMessage() {
		Demande d = demandes.poser(MOI, CLIENT_A, "X", StatutDemande.EN_COURS);
		demandes.conflitAuFlush = () -> d.setStatut(StatutDemande.ANNULEE);
		assertThatThrownBy(() -> service.ajouterMessagePartenaire(d.getId(), VisibiliteMessage.PUBLIC, "Bonjour"))
			.isInstanceOf(DonneeInvalide.class)
			.hasMessageContaining("réessayez");
		assertThat(messages.lignes).isEmpty();
	}

	@Test
	void chaqueMessageTouchePuisVideLaDemandeAvantDEcrire() {
		Demande d = demandes.poser(MOI, CLIENT_A, "X", StatutDemande.EN_COURS);
		int avant = demandes.flushs.get();
		service.ajouterMessagePartenaire(d.getId(), VisibiliteMessage.PUBLIC, "un");
		enClient(21L, CLIENT_A, MOI);
		service.ajouterMessageClient(d.getId(), "deux");
		assertThat(demandes.flushs.get() - avant).isEqualTo(2);
		assertThat(demandes.ecritures.get()).isEqualTo(2);
	}

	// ---- mise à jour concurrente (verrou optimiste)

	@Test
	void uneReponseClientConcurrenteAUneAnnulationNeRessusciteJamaisLaDemande() {
		Demande d = demandes.poser(MOI, CLIENT_A, "X", StatutDemande.TERMINEE);
		enClient(21L, CLIENT_A, MOI);
		// Pendant la réponse, le partenaire annule : la base garde ANNULEE et notre écriture périmée est refusée.
		demandes.conflitAuFlush = () -> d.setStatut(StatutDemande.ANNULEE);
		assertThatThrownBy(() -> service.ajouterMessageClient(d.getId(), "Ce n'est pas résolu"))
			.isInstanceOf(DonneeInvalide.class)
			.hasMessageContaining("vient d'être modifiée")
			.hasMessageContaining("réessayez");
		assertThat(d.getStatut()).isEqualTo(StatutDemande.ANNULEE);
	}

	@Test
	void unConflitSurUneActionDeTraitementDonneUneErreurNeutreSansPropagerLExceptionTechnique() {
		Demande d = demandes.poser(MOI, CLIENT_A, "X", StatutDemande.EN_COURS);
		List<Runnable> actions = List.of(() -> service.changerStatut(d.getId(), StatutDemande.TERMINEE),
				() -> service.changerPriorite(d.getId(), PrioriteDemande.URGENTE),
				() -> service.changerType(d.getId(), "DEVIS"), () -> service.rattacherClient(d.getId(), CLIENT_B),
				() -> service.sePrendreEnCharge(d.getId()), () -> service.seLiberer(d.getId()));
		for (Runnable a : actions) {
			demandes.conflitAuFlush = () -> {
			};
			assertThatThrownBy(a::run).isInstanceOf(DonneeInvalide.class).hasMessageContaining("réessayez");
		}
	}

	@Test
	void chaqueMiseAJourVideLeContexteALaFinDeLaMethodePourDetecterUnConflitDansLaTransaction() {
		Demande d = demandes.poser(MOI, CLIENT_A, "X", StatutDemande.EN_COURS);
		int avant = demandes.flushs.get();
		service.changerStatut(d.getId(), StatutDemande.TERMINEE);
		service.changerPriorite(d.getId(), PrioriteDemande.URGENTE);
		service.changerType(d.getId(), "DEVIS");
		service.sePrendreEnCharge(d.getId());
		service.seLiberer(d.getId());
		service.rattacherClient(d.getId(), CLIENT_B);
		assertThat(demandes.flushs.get() - avant).isEqualTo(6);
	}

	@Test
	void lEntiteDemandePorteUnVerrouOptimiste() throws Exception {
		java.lang.reflect.Field f = Demande.class.getDeclaredField("version");
		assertThat(f.isAnnotationPresent(jakarta.persistence.Version.class)).isTrue();
	}

	// ---- lectures

	@Test
	void detailClientNeContientAucunMessagePriveEtNeLitQueLesPublics() {
		Demande d = demandes.poser(MOI, CLIENT_A, "Sienne", StatutDemande.EN_COURS);
		messages.poser(d.getId(), VisibiliteMessage.PUBLIC, "Visible");
		messages.poser(d.getId(), VisibiliteMessage.PRIVE, "NOTE-INTERNE-SECRETE");
		enClient(21L, CLIENT_A, MOI);
		DetailClient detail = service.detailClient(d.getId());
		assertThat(detail.messages()).extracting(MessageClientVue::contenu).containsExactly("Visible");
		assertThat(detail.toString()).doesNotContain("NOTE-INTERNE-SECRETE");
		assertThat(messages.lecturesPartenaire.get()).as("jamais la lecture du partenaire").isZero();
		assertThat(messages.lecturesPubliques.get()).isEqualTo(1);
	}

	@Test
	void lesMessagesSystemesNeSontJamaisVusDuClient() {
		long id = creerDemande(CLIENT_A);
		service.changerStatut(id, StatutDemande.EN_COURS);
		service.sePrendreEnCharge(id);
		service.rattacherClient(id, CLIENT_B);
		enPartenaire("demandes.lire", "demandes.creer", "demandes.traiter");
		service.ajouterMessagePartenaire(id, VisibiliteMessage.PUBLIC, "Réponse publique");
		assertThat(service.detailPartenaire(id).messages().size()).isGreaterThan(4);
		enClient(21L, CLIENT_B, MOI);
		assertThat(service.detailClient(id).messages()).extracting(MessageClientVue::contenu)
			.containsExactly("Réponse publique");
	}

	@Test
	void lesTypesExposesAuClientNeContiennentAucunChampInterne() {
		Set<String> interdits = Set.of("visibilite", "auteurUserId", "partenaireSocieteId", "assigneUserId",
				"creeParUserId", "demandeurEmail", "demandeurTelephone", "demandeurNom", "clientSocieteId",
				"priorite", "canal");
		for (Class<?> c : new Class<?>[] { MessageClientVue.class, DemandeClientVue.class }) {
			assertThat(Arrays.stream(c.getRecordComponents()).map(r -> r.getName()).toList()).as(c.getSimpleName())
				.doesNotContainAnyElementsOf(interdits);
		}
		List<Object> types = new ArrayList<>(Arrays.stream(DetailClient.class.getRecordComponents()).map(r -> (Object) r.getType()).toList());
		assertThat(types).doesNotContain(MessageVue.class, DemandeVue.class, Demande.class, Message.class);
	}

	@Test
	void detailClientIndiqueLesMessagesDuClientLuiMeme() {
		Demande d = demandes.poser(MOI, CLIENT_A, "Sienne", StatutDemande.EN_COURS);
		enClient(21L, CLIENT_A, MOI);
		service.ajouterMessageClient(d.getId(), "de moi");
		enPartenaire("demandes.lire");
		service.ajouterMessagePartenaire(d.getId(), VisibiliteMessage.PUBLIC, "du support");
		enClient(21L, CLIENT_A, MOI);
		List<MessageClientVue> vue = service.detailClient(d.getId()).messages();
		assertThat(vue).extracting(MessageClientVue::moi).containsExactly(true, false);
	}

	@Test
	void detailPartenaireAvecTraiterVoitLePrive() {
		Demande d = demandes.poser(MOI, CLIENT_A, "X", StatutDemande.EN_COURS);
		messages.poser(d.getId(), VisibiliteMessage.PUBLIC, "pub");
		messages.poser(d.getId(), VisibiliteMessage.PRIVE, "priv");
		DetailPartenaire detail = service.detailPartenaire(d.getId());
		assertThat(detail.messages()).extracting(MessageVue::contenu).containsExactly("pub", "priv");
		assertThat(detail.peutTraiter()).isTrue();
	}

	@Test
	void detailPartenaireAvecLireSeulNeVoitPasLePrive() {
		Demande d = demandes.poser(MOI, CLIENT_A, "X", StatutDemande.EN_COURS);
		messages.poser(d.getId(), VisibiliteMessage.PUBLIC, "pub");
		messages.poser(d.getId(), VisibiliteMessage.PRIVE, "priv");
		enPartenaire("demandes.lire");
		DetailPartenaire detail = service.detailPartenaire(d.getId());
		assertThat(detail.messages()).extracting(MessageVue::contenu).containsExactly("pub");
		assertThat(detail.peutTraiter()).isFalse();
		assertThat(messages.lecturesPartenaire.get()).isZero();
	}

	@Test
	void listerFiltreParStatutMoiClientEtTexte() {
		demandes.poser(MOI, CLIENT_A, "Imprimante", StatutDemande.NOUVELLE);
		Demande b = demandes.poser(MOI, CLIENT_B, "Réseau lent", StatutDemande.EN_COURS);
		b.setAssigneUserId(USER);
		Demande c = demandes.poser(MOI, CLIENT_B, "Écran", StatutDemande.EN_COURS);
		c.setAssigneUserId(55L);
		assertThat(service.lister(FiltreListe.tout()).total()).isEqualTo(3);
		assertThat(service.lister(new FiltreListe(StatutDemande.EN_COURS, false, null, null, 0, 10)).total())
			.isEqualTo(2);
		assertThat(service.lister(new FiltreListe(null, true, null, null, 0, 10)).elements())
			.extracting(DemandeVue::titre).containsExactly("Réseau lent");
		assertThat(service.lister(new FiltreListe(null, false, CLIENT_B, null, 0, 10)).total()).isEqualTo(2);
		assertThat(service.lister(new FiltreListe(null, false, null, "imprim", 0, 10)).elements())
			.extracting(DemandeVue::titre).containsExactly("Imprimante");
		assertThat(service.lister(new FiltreListe(StatutDemande.EN_COURS, true, CLIENT_B, "réseau", 0, 10)).total())
			.isEqualTo(1);
	}

	@Test
	void listerParClientEtranger() {
		assertThatThrownBy(() -> service.lister(new FiltreListe(null, false, CLIENT_AUTRE, null, 0, 10)))
			.isInstanceOf(Introuvable.class);
	}

	@Test
	void laPaginationEstBorneeACinquante() {
		for (int i = 0; i < 60; i++) {
			demandes.poser(MOI, CLIENT_A, "D" + i, StatutDemande.NOUVELLE);
		}
		assertThat(service.lister(new FiltreListe(null, false, null, null, 0, 1000)).elements()).hasSize(50);
		assertThat(demandes.dernierePage.getPageSize()).isEqualTo(50);
		assertThat(service.lister(new FiltreListe(null, false, null, null, -3, 0)).elements()).isNotEmpty();
		assertThat(demandes.dernierePage.getPageNumber()).isZero();
		assertThat(demandes.dernierePage.getPageSize()).isBetween(1, 50);
		enClient(21L, CLIENT_A, MOI);
		assertThat(service.listerPourClient(0, 9999).elements()).hasSize(50);
	}

	@Test
	void leTexteDeRechercheEstBorneEtEchappe() {
		assertThatThrownBy(() -> service.lister(new FiltreListe(null, false, null, "x".repeat(101), 0, 10)))
			.isInstanceOf(DonneeInvalide.class);
		demandes.poser(MOI, CLIENT_A, "Reste 100% sûr", StatutDemande.NOUVELLE);
		demandes.poser(MOI, CLIENT_A, "Autre_chose", StatutDemande.NOUVELLE);
		demandes.poser(MOI, CLIENT_A, "Urgent!", StatutDemande.NOUVELLE);
		demandes.poser(MOI, CLIENT_A, "Autre chose banale", StatutDemande.NOUVELLE);
		// « % », « _ » et « ! » saisis ne sont jamais des jokers : chacun ne ramène que le titre qui le contient.
		assertThat(service.lister(new FiltreListe(null, false, null, "%", 0, 10)).elements())
			.extracting(DemandeVue::titre).containsExactly("Reste 100% sûr");
		assertThat(service.lister(new FiltreListe(null, false, null, "_", 0, 10)).elements())
			.extracting(DemandeVue::titre).containsExactly("Autre_chose");
		assertThat(service.lister(new FiltreListe(null, false, null, "!", 0, 10)).elements())
			.extracting(DemandeVue::titre).containsExactly("Urgent!");
		assertThat(service.lister(new FiltreListe(null, false, null, "chose", 0, 10)).total()).isEqualTo(2);
	}

	@Test
	void listerPourClientNeRamenePasLesDemandesDesAutres() {
		demandes.poser(MOI, CLIENT_A, "A1", StatutDemande.NOUVELLE);
		demandes.poser(MOI, CLIENT_B, "B1", StatutDemande.NOUVELLE);
		demandes.poser(AUTRE_PARTENAIRE, CLIENT_A, "Piège", StatutDemande.NOUVELLE);
		enClient(21L, CLIENT_A, MOI);
		assertThat(service.listerPourClient(0, 10).elements()).extracting(DemandeClientVue::titre)
			.containsExactly("A1");
	}

	@Test
	void compterEnCoursCompteNouvelleEtEnCoursDuClient() {
		demandes.poser(MOI, CLIENT_A, "1", StatutDemande.NOUVELLE);
		demandes.poser(MOI, CLIENT_A, "2", StatutDemande.EN_COURS);
		demandes.poser(MOI, CLIENT_A, "3", StatutDemande.TERMINEE);
		demandes.poser(MOI, CLIENT_A, "4", StatutDemande.ANNULEE);
		demandes.poser(MOI, CLIENT_B, "5", StatutDemande.NOUVELLE);
		assertThat(service.compterEnCours(CLIENT_A)).isEqualTo(2);
		assertThatThrownBy(() -> service.compterEnCours(CLIENT_AUTRE)).isInstanceOf(Introuvable.class);
		assertThat(service.compterEnCoursPartenaire()).isEqualTo(3);
	}

	// ---- structure

	@Test
	void leServiceNOffreAucuneSuppression() {
		for (Method m : DemandeService.class.getMethods()) {
			if (m.getDeclaringClass() != DemandeService.class || Modifier.isStatic(m.getModifiers())) {
				continue;
			}
			String n = m.getName().toLowerCase();
			assertThat(n).as(m.getName()).doesNotStartWith("supprim").doesNotStartWith("delete")
				.doesNotStartWith("remove").doesNotStartWith("efface").doesNotStartWith("purge");
		}
	}

	@Test
	void aucuneMethodePubliqueNeRetourneUneEntiteJpa() {
		for (Method m : DemandeService.class.getDeclaredMethods()) {
			if (!Modifier.isPublic(m.getModifiers())) {
				continue;
			}
			assertThat(m.getReturnType()).as(m.getName()).isNotIn(Demande.class, Message.class);
			assertThat(Arrays.asList(m.getParameterTypes())).as(m.getName()).doesNotContain(Demande.class,
					Message.class);
		}
	}

	// ---- concurrence

	@Test
	void deuxCreationsSimultaneesOntDesReferencesDistinctes() throws Exception {
		DemandeService large = nouveauService(new LimiteurCreations(Clock.systemUTC(), 100_000, 100));
		ExecutorService pool = Executors.newFixedThreadPool(8);
		try {
			List<Future<String>> taches = new ArrayList<>();
			for (int i = 0; i < 200; i++) {
				final int n = i;
				taches.add(pool.submit(() -> large.creerParPartenaire(saisie(null, "T" + n)).reference()));
			}
			Set<String> vues = new HashSet<>();
			for (Future<String> f : taches) {
				assertThat(vues.add(f.get())).as("référence en double").isTrue();
			}
			assertThat(vues).hasSize(200);
			assertThat(demandes.lignes).hasSize(200);
		}
		finally {
			pool.shutdownNow();
		}
	}

}
