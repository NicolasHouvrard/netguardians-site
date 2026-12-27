package com.logicielpourtous.site.features.plateforme;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.logicielpourtous.site.features.plateforme.ProtectionWidgetPublic.Refus;
import com.logicielpourtous.site.sdk.WidgetPublicDeclare;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.ModelAndView;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

/**
 * Unitaire : jeton HMAC, limitation de débit, taille du corps, champ piège et réponses de refus de
 * {@link ProtectionWidgetPublic}. Horloge injectée, aucun {@code sleep}.
 */
class ProtectionWidgetPublicTest {

	private static final String SECRET = "secret-de-test-assez-long-pour-hmac-0123456789";

	private static final WidgetPublicDeclare FORMULAIRE = new WidgetPublicDeclare("formulaire", "F", "/f", "/envoi");

	private static final WidgetPublicDeclare AUTRE = new WidgetPublicDeclare("autre", "A", "/a", "/envoi-autre");

	private static final WidgetPublicDeclare LECTURE = new WidgetPublicDeclare("lecture", "L", "/l", null);

	private HorlogeMutable horloge;

	private ProtectionWidgetPublic protection;

	private SpringTemplateEngine moteur;

	@BeforeEach
	void init() {
		horloge = new HorlogeMutable();
		ClassLoaderTemplateResolver r = new ClassLoaderTemplateResolver();
		r.setPrefix("templates/");
		r.setSuffix(".html");
		r.setTemplateMode(TemplateMode.HTML);
		r.setCharacterEncoding("UTF-8");
		moteur = new SpringTemplateEngine();
		moteur.setTemplateResolver(r);
		protection = nouvelle(SECRET);
	}

	private ProtectionWidgetPublic nouvelle(String secret) {
		return nouvelle(secret, 200);
	}

	private ProtectionWidgetPublic nouvelle(String secret, int limiteGlobale) {
		return nouvelle(secret, 10, limiteGlobale, 30);
	}

	private ProtectionWidgetPublic nouvelle(String secret, int limiteAdresse, int limiteGlobale, int limiteBloc48) {
		return new ProtectionWidgetPublic(secret, limiteAdresse, limiteGlobale, limiteBloc48,
				Duration.ofHours(2).toMillis(), 2000L, 16384L, horloge, () -> moteur);
	}

	private void apres(long secondes) {
		horloge.avancer(Duration.ofSeconds(secondes));
	}

	// ---- jeton ----

	@Test
	void jeton_valide_apres_l_age_minimal() {
		String jeton = protection.emettre("x", "formulaire");
		assertThat(jeton).hasSize(64).matches("[A-Za-z0-9_-]{64}");
		apres(3);
		assertThat(protection.verifier("x", "formulaire", jeton)).isEmpty();
	}

	@Test
	void jeton_reutilisable_pendant_sa_validite() {
		String jeton = protection.emettre("x", "formulaire");
		apres(3);
		assertThat(protection.verifier("x", "formulaire", jeton)).isEmpty();
		apres(3600);
		assertThat(protection.verifier("x", "formulaire", jeton)).isEmpty();
		apres(3600 - 4); // 2 h moins un peu : encore valable
		assertThat(protection.verifier("x", "formulaire", jeton)).isEmpty();
	}

	@Test
	void chaque_emission_donne_un_jeton_different() {
		assertThat(protection.emettre("x", "formulaire")).isNotEqualTo(protection.emettre("x", "formulaire"));
	}

	@Test
	void jeton_trop_recent_est_refuse() {
		String jeton = protection.emettre("x", "formulaire");
		assertThat(protection.verifier("x", "formulaire", jeton)).contains(Refus.TROP_RAPIDE);
		apres(1);
		assertThat(protection.verifier("x", "formulaire", jeton)).contains(Refus.TROP_RAPIDE);
		apres(1);
		assertThat(protection.verifier("x", "formulaire", jeton)).isEmpty();
	}

	@Test
	void jeton_expire_apres_deux_heures() {
		String jeton = protection.emettre("x", "formulaire");
		apres(7200);
		assertThat(protection.verifier("x", "formulaire", jeton)).isEmpty();
		apres(1);
		assertThat(protection.verifier("x", "formulaire", jeton)).contains(Refus.JETON_EXPIRE);
	}

	@Test
	void jeton_falsifie_est_refuse() {
		String jeton = protection.emettre("x", "formulaire");
		apres(3);
		for (int i : new int[] { 0, 5, 15, 16, 30, 47, 63 }) {
			char c = jeton.charAt(i);
			String faux = jeton.substring(0, i) + (c == 'A' ? 'B' : 'A') + jeton.substring(i + 1);
			assertThat(protection.verifier("x", "formulaire", faux)).as("caractere " + i).contains(Refus.JETON_INVALIDE);
		}
	}

	@Test
	void horodatage_modifie_avec_le_meme_hmac_est_refuse() {
		// Un jeton recent dont on antidate l'horodatage pour le faire passer pour assez ancien : le HMAC ne suit pas.
		String jeton = protection.emettre("x", "formulaire");
		byte[] brut = Base64.getUrlDecoder().decode(jeton);
		long ts = ByteBuffer.wrap(brut).getLong() - 10_000L;
		ByteBuffer.wrap(brut).putLong(ts);
		apres(3);
		assertThat(protection.verifier("x", "formulaire", Base64.getUrlEncoder().withoutPadding().encodeToString(brut)))
			.contains(Refus.JETON_INVALIDE);
	}

	@Test
	void jeton_tronque_ou_trop_long_ou_mal_forme_est_invalide() {
		String jeton = protection.emettre("x", "formulaire");
		apres(3);
		assertThat(protection.verifier("x", "formulaire", jeton.substring(0, 63))).contains(Refus.JETON_INVALIDE);
		assertThat(protection.verifier("x", "formulaire", jeton + "A")).contains(Refus.JETON_INVALIDE);
		assertThat(protection.verifier("x", "formulaire", "A".repeat(100_000))).contains(Refus.JETON_INVALIDE);
		assertThat(protection.verifier("x", "formulaire", "!".repeat(64))).contains(Refus.JETON_INVALIDE);
		assertThat(protection.verifier("x", "formulaire", "=".repeat(64))).contains(Refus.JETON_INVALIDE);
		assertThat(protection.verifier("x", "formulaire", jeton.substring(0, 63) + "+")).contains(Refus.JETON_INVALIDE);
		assertThat(protection.verifier("x", "formulaire", jeton.substring(0, 63) + " ")).contains(Refus.JETON_INVALIDE);
		assertThat(protection.verifier("x", "formulaire", " " + jeton)).contains(Refus.JETON_INVALIDE);
	}

	@Test
	void jeton_absent() {
		assertThat(protection.verifier("x", "formulaire", null)).contains(Refus.JETON_ABSENT);
		assertThat(protection.verifier("x", "formulaire", "")).contains(Refus.JETON_ABSENT);
	}

	@Test
	void jeton_lie_au_widget_et_au_plugin() {
		String jeton = protection.emettre("x", "formulaire");
		apres(3);
		assertThat(protection.verifier("x", "autre", jeton)).contains(Refus.JETON_INVALIDE);
		assertThat(protection.verifier("y", "formulaire", jeton)).contains(Refus.JETON_INVALIDE);
	}

	@Test
	void jeton_d_un_autre_secret_est_refuse() {
		String jeton = nouvelle("un-tout-autre-secret-serveur-0123456789abcdef").emettre("x", "formulaire");
		apres(3);
		assertThat(protection.verifier("x", "formulaire", jeton)).contains(Refus.JETON_INVALIDE);
	}

	@Test
	void la_cle_est_derivee_avec_le_separateur_de_domaine_et_jamais_le_secret_brut() throws Exception {
		long ts = horloge.millis();
		byte[] sel = new byte[8];
		String widget = "x:formulaire";
		byte[] clefBrute = SECRET.getBytes(StandardCharsets.UTF_8);
		byte[] clefDerivee = hmac(clefBrute, "widget-public".getBytes(StandardCharsets.UTF_8));
		apres(3);
		assertThat(protection.verifier("x", "formulaire", construire(clefDerivee, widget, ts, sel))).isEmpty();
		assertThat(protection.verifier("x", "formulaire", construire(clefBrute, widget, ts, sel)))
			.contains(Refus.JETON_INVALIDE);
	}

	private static String construire(byte[] cle, String widget, long ts, byte[] sel) throws Exception {
		byte[] w = widget.getBytes(StandardCharsets.UTF_8);
		ByteBuffer donnees = ByteBuffer.allocate(w.length + 1 + 16);
		donnees.put(w).put((byte) 0).putLong(ts).put(sel);
		byte[] mac = hmac(cle, donnees.array());
		ByteBuffer brut = ByteBuffer.allocate(48);
		brut.putLong(ts).put(sel).put(mac);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(brut.array());
	}

	private static byte[] hmac(byte[] cle, byte[] donnees) throws Exception {
		Mac mac = Mac.getInstance("HmacSHA256");
		mac.init(new SecretKeySpec(cle, "HmacSHA256"));
		return mac.doFinal(donnees);
	}

	@Test
	void secret_vide_est_refuse_au_demarrage() {
		assertThatThrownBy(() -> nouvelle("")).isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> nouvelle("   ")).isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> nouvelle(null)).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void chaque_octet_de_la_signature_compte() {
		// Comportemental : le jeton valide est accepte, et la modification d'UN seul octet de la signature, a chacune
		// des 32 positions, est refusee (aucune position n'est ignoree par la comparaison).
		String jeton = protection.emettre("x", "formulaire");
		apres(3);
		assertThat(protection.verifier("x", "formulaire", jeton)).isEmpty();
		byte[] brut = Base64.getUrlDecoder().decode(jeton);
		for (int i = 16; i < 48; i++) {
			byte[] faux = brut.clone();
			faux[i] ^= 1;
			assertThat(protection.verifier("x", "formulaire", Base64.getUrlEncoder().withoutPadding().encodeToString(faux)))
				.as("octet de signature " + i).contains(Refus.JETON_INVALIDE);
		}
	}

	// ---- intercepteur : envois ----

	private static String ipv4(int i) {
		return "172." + (16 + (i >> 16 & 15)) + "." + (i >> 8 & 255) + "." + (i & 255);
	}

	private static final AtomicLong ADRESSES = new AtomicLong();

	private static String adresseNeuve() {
		long n = ADRESSES.incrementAndGet();
		return "10." + (n >> 16 & 255) + "." + (n >> 8 & 255) + "." + (n & 255);
	}

	private MockHttpServletRequest post(String adresse, String corps) {
		MockHttpServletRequest r = new MockHttpServletRequest("POST", "/pub/x/envoi");
		r.setRemoteAddr(adresse);
		r.setContentType("application/x-www-form-urlencoded");
		r.setContent(corps.getBytes(StandardCharsets.UTF_8));
		r.addHeader("Content-Length", String.valueOf(corps.getBytes(StandardCharsets.UTF_8).length));
		return r;
	}

	/** Passe la requête par le filtre de borne (comme en vrai) puis par l'intercepteur ; vrai si le plugin serait appelé. */
	private boolean jouer(WidgetPublicDeclare widget, MockHttpServletRequest requete, MockHttpServletResponse reponse)
			throws Exception {
		return jouerRequete(widget, requete, reponse);
	}

	private boolean jouerRequete(WidgetPublicDeclare widget, HttpServletRequest requete, MockHttpServletResponse reponse)
			throws Exception {
		MockFilterChain chaine = new MockFilterChain();
		new FiltreCorpsPublic(16384L).doFilter(requete, reponse, chaine);
		HttpServletRequest vue = (HttpServletRequest) chaine.getRequest();
		HandlerInterceptor i = protection.intercepteur("x", widget);
		return i.preHandle(vue, reponse, new Object());
	}

	private String corps(String jeton, String piege) {
		return "_jeton=" + jeton + "&site_web=" + piege + "&nom=Alice";
	}

	private String jetonPret(WidgetPublicDeclare w) {
		String j = protection.emettre("x", w.id());
		apres(3);
		return j;
	}

	private void assertRefus(MockHttpServletResponse r, Refus motif) throws Exception {
		assertThat(r.getStatus()).isEqualTo(200);
		assertThat(r.getHeader("X-Widget-Refus")).isEqualTo(motif.code());
		assertThat(r.getHeader("Cache-Control")).isEqualTo("no-store");
		assertThat(r.getContentType()).isEqualTo("text/html;charset=UTF-8");
		assertThat(r.getContentAsString()).contains("alert").contains(motif == Refus.DEBIT
				? "Trop d&#39;envois, réessayez plus tard." : "Envoi refusé. Rechargez la page puis réessayez.");
	}

	@Test
	void envoi_valide_atteint_le_plugin() throws Exception {
		MockHttpServletResponse rep = new MockHttpServletResponse();
		assertThat(jouer(FORMULAIRE, post(adresseNeuve(), corps(jetonPret(FORMULAIRE), "")), rep)).isTrue();
		assertThat(rep.getContentAsString()).isEmpty();
		assertThat(rep.getHeader("X-Widget-Refus")).isNull();
	}

	@Test
	void jeton_absent_falsifie_autre_widget_expire_trop_recent_sont_refuses() throws Exception {
		String adresse = adresseNeuve();
		MockHttpServletResponse r = new MockHttpServletResponse();
		assertThat(jouer(FORMULAIRE, post(adresse, "nom=Alice"), r)).isFalse();
		assertRefus(r, Refus.JETON_ABSENT);

		String bon = jetonPret(FORMULAIRE);
		r = new MockHttpServletResponse();
		assertThat(jouer(FORMULAIRE, post(adresse, corps(bon.substring(0, 63) + (bon.endsWith("A") ? "B" : "A"), "")), r))
			.isFalse();
		assertRefus(r, Refus.JETON_INVALIDE);

		r = new MockHttpServletResponse();
		assertThat(jouer(AUTRE, post(adresse, corps(bon, "")), r)).isFalse();
		assertRefus(r, Refus.JETON_INVALIDE);

		String recent = protection.emettre("x", "formulaire");
		r = new MockHttpServletResponse();
		assertThat(jouer(FORMULAIRE, post(adresse, corps(recent, "")), r)).isFalse();
		assertRefus(r, Refus.TROP_RAPIDE);

		apres(7200 + 5);
		r = new MockHttpServletResponse();
		assertThat(jouer(FORMULAIRE, post(adresse, corps(bon, "")), r)).isFalse();
		assertRefus(r, Refus.JETON_EXPIRE);
	}

	@Test
	void deux_champs_jeton_sont_une_anomalie() throws Exception {
		String bon = jetonPret(FORMULAIRE);
		MockHttpServletResponse r = new MockHttpServletResponse();
		assertThat(jouer(FORMULAIRE, post(adresseNeuve(), "_jeton=" + bon + "&_jeton=" + bon), r)).isFalse();
		assertRefus(r, Refus.JETON_INVALIDE);
	}

	@Test
	void champ_piege_rempli_donne_200_vide_sans_en_tete_revelateur_et_sans_appel() throws Exception {
		MockHttpServletResponse r = new MockHttpServletResponse();
		assertThat(jouer(FORMULAIRE, post(adresseNeuve(), corps(jetonPret(FORMULAIRE), "http%3A%2F%2Fspam")), r))
			.isFalse();
		assertThat(r.getStatus()).isEqualTo(200);
		assertThat(r.getContentAsString()).isEmpty();
		assertThat(r.getHeader("X-Widget-Refus")).isNull();
		assertThat(r.getHeader("Cache-Control")).isEqualTo("no-store");
	}

	@Test
	void le_champ_piege_est_controle_apres_le_jeton() throws Exception {
		// Sans jeton valable, un piege rempli ne revele rien : c'est le refus de jeton qui repond.
		MockHttpServletResponse r = new MockHttpServletResponse();
		assertThat(jouer(FORMULAIRE, post(adresseNeuve(), corps("", "spam")), r)).isFalse();
		assertRefus(r, Refus.JETON_ABSENT);
	}

	@Test
	void onzieme_envoi_de_l_heure_est_refuse_avec_retry_after() throws Exception {
		String adresse = adresseNeuve();
		String jeton = jetonPret(FORMULAIRE);
		for (int i = 0; i < 10; i++) {
			assertThat(jouer(FORMULAIRE, post(adresse, corps(jeton, "")), new MockHttpServletResponse()))
				.as("envoi " + (i + 1)).isTrue();
		}
		MockHttpServletResponse r = new MockHttpServletResponse();
		assertThat(jouer(FORMULAIRE, post(adresse, corps(jeton, "")), r)).isFalse();
		assertRefus(r, Refus.DEBIT);
		long retry = Long.parseLong(r.getHeader("Retry-After"));
		assertThat(retry).isBetween(1L, 3600L);

		// Une autre adresse n'est pas bloquee ; un autre widget non plus.
		assertThat(jouer(FORMULAIRE, post(adresseNeuve(), corps(jeton, "")), new MockHttpServletResponse())).isTrue();
		assertThat(jouer(AUTRE, post(adresse, corps(jetonPret(AUTRE), "")), new MockHttpServletResponse())).isTrue();

		// Quota remis a zero apres l'heure (horloge, pas de sleep).
		apres(3600);
		assertThat(jouer(FORMULAIRE, post(adresse, corps(jeton, "")), new MockHttpServletResponse())).isTrue();
	}

	@Test
	void les_requetes_invalides_ne_consomment_pas_le_quota() throws Exception {
		String adresse = adresseNeuve();
		String jeton = jetonPret(FORMULAIRE);
		for (int i = 0; i < 30; i++) {
			assertThat(jouer(FORMULAIRE, post(adresse, "nom=sans-jeton"), new MockHttpServletResponse())).isFalse();
			assertThat(jouer(FORMULAIRE, post(adresse, corps("A".repeat(64), "")), new MockHttpServletResponse()))
				.isFalse();
			assertThat(jouer(FORMULAIRE, post(adresse, corps(jeton, "robot")), new MockHttpServletResponse())).isFalse();
		}
		assertThat(protection.nombreDeCles()).isZero();
		for (int i = 0; i < 10; i++) {
			assertThat(jouer(FORMULAIRE, post(adresse, corps(jeton, "")), new MockHttpServletResponse())).isTrue();
		}
	}

	@Test
	void la_memoire_du_compteur_est_bornee() throws Exception {
		protection = nouvelle(SECRET, 1_000_000);
		String jeton = jetonPret(FORMULAIRE);
		for (int i = 0; i < ProtectionWidgetPublic.ENTREES_MAX + 5_000; i++) {
			protection.prendrePlace(ipv4(i), "x", "formulaire");
		}
		assertThat(protection.nombreDeCles()).isLessThanOrEqualTo(ProtectionWidgetPublic.ENTREES_MAX);
		// Une adresse neuve est encore comptee normalement apres l'eviction.
		String adresse = adresseNeuve();
		for (int i = 0; i < 10; i++) {
			assertThat(jouer(FORMULAIRE, post(adresse, corps(jeton, "")), new MockHttpServletResponse())).isTrue();
		}
		assertThat(jouer(FORMULAIRE, post(adresse, corps(jeton, "")), new MockHttpServletResponse())).isFalse();
	}

	@Test
	void les_anciennes_entrees_sont_purgees() {
		for (int i = 0; i < 100; i++) {
			protection.prendrePlace(ipv4(i), "x", "formulaire");
		}
		assertThat(protection.nombreDeCles()).isEqualTo(100);
		apres(3600 + 61);
		protection.prendrePlace("192.0.2.1", "x", "formulaire");
		assertThat(protection.nombreDeCles()).isEqualTo(1);
	}

	// ---- taille ----

	@Test
	void content_length_trop_grand_est_refuse_sans_lire_le_corps() throws Exception {
		MockHttpServletRequest requete = post(adresseNeuve(), corps(jetonPret(FORMULAIRE), ""));
		requete.removeHeader("Content-Length");
		requete.addHeader("Content-Length", "16385");
		MockHttpServletResponse r = new MockHttpServletResponse();
		assertThat(jouer(FORMULAIRE, requete, r)).isFalse();
		assertRefus(r, Refus.TAILLE);
	}

	@Test
	void content_length_trop_grand_est_refuse_meme_sans_le_filtre() throws Exception {
		MockHttpServletRequest requete = post(adresseNeuve(), corps(jetonPret(FORMULAIRE), ""));
		requete.removeHeader("Content-Length");
		requete.addHeader("Content-Length", "99999999");
		MockHttpServletResponse r = new MockHttpServletResponse();
		assertThat(protection.intercepteur("x", FORMULAIRE).preHandle(requete, r, new Object())).isFalse();
		assertRefus(r, Refus.TAILLE);
	}

	@Test
	void corps_trop_grand_sans_content_length_est_refuse() throws Exception {
		String jeton = jetonPret(FORMULAIRE);
		String gros = corps(jeton, "") + "&remplissage=" + "a".repeat(20_000);
		MockHttpServletRequest requete = new MockHttpServletRequest("POST", "/pub/x/envoi");
		requete.setRemoteAddr(adresseNeuve());
		requete.setContentType("application/x-www-form-urlencoded");
		requete.addHeader("Transfer-Encoding", "chunked");
		requete.setContent(gros.getBytes(StandardCharsets.UTF_8));
		// Comme sur un vrai serveur pour un corps en morceaux : aucune longueur connue (le mock, lui, la deduit).
		HttpServletRequest enMorceaux = new HttpServletRequestWrapper(requete) {
			@Override
			public long getContentLengthLong() {
				return -1;
			}

			@Override
			public int getContentLength() {
				return -1;
			}
		};
		MockHttpServletResponse r = new MockHttpServletResponse();
		assertThat(jouerRequete(FORMULAIRE, enMorceaux, r)).isFalse();
		assertRefus(r, Refus.TAILLE);
	}

	@Test
	void la_lecture_est_bornee_meme_pour_un_flot_sans_fin() throws Exception {
		AtomicLong lus = new AtomicLong();
		MockHttpServletRequest base = new MockHttpServletRequest("POST", "/pub/x/envoi");
		base.setContentType("application/x-www-form-urlencoded");
		base.addHeader("Transfer-Encoding", "chunked");
		HttpServletRequest infini = new HttpServletRequestWrapper(base) {
			@Override
			public ServletInputStream getInputStream() {
				return new ServletInputStream() {
					@Override
					public int read() {
						lus.incrementAndGet();
						return 'a';
					}

					@Override
					public int read(byte[] b, int off, int len) {
						lus.addAndGet(len);
						java.util.Arrays.fill(b, off, off + len, (byte) 'a');
						return len;
					}

					@Override
					public boolean isFinished() {
						return false;
					}

					@Override
					public boolean isReady() {
						return true;
					}

					@Override
					public void setReadListener(jakarta.servlet.ReadListener l) {
					}
				};
			}
		};
		MockFilterChain chaine = new MockFilterChain();
		new FiltreCorpsPublic(16384L).doFilter(infini, new MockHttpServletResponse(), chaine);
		assertThat(lus.get()).isLessThanOrEqualTo(16384L + 8192L);
		assertThat(chaine.getRequest().getAttribute(FiltreCorpsPublic.ATTRIBUT_DEPASSE)).isEqualTo(true);
	}

	@Test
	void un_corps_exactement_a_la_borne_passe() throws Exception {
		String jeton = jetonPret(FORMULAIRE);
		String debut = corps(jeton, "") + "&r=";
		String exact = debut + "a".repeat(16384 - debut.length());
		assertThat(exact.length()).isEqualTo(16384);
		MockHttpServletResponse r = new MockHttpServletResponse();
		assertThat(jouer(FORMULAIRE, post(adresseNeuve(), exact), r)).isTrue();
		String trop = exact + "a";
		r = new MockHttpServletResponse();
		assertThat(jouer(FORMULAIRE, post(adresseNeuve(), trop), r)).isFalse();
		assertRefus(r, Refus.TAILLE);
	}

	// ---- affichage (GET) ----

	@Test
	void get_ajoute_un_jeton_neuf_et_l_url_d_envoi_au_modele() throws Exception {
		HandlerInterceptor i = protection.intercepteur("x", FORMULAIRE);
		MockHttpServletRequest get = new MockHttpServletRequest("GET", "/pub/x/f");
		assertThat(i.preHandle(get, new MockHttpServletResponse(), new Object())).isTrue();
		ModelAndView a = new ModelAndView("plugins/x/vue");
		ModelAndView b = new ModelAndView("plugins/x/vue");
		i.postHandle(get, new MockHttpServletResponse(), new Object(), a);
		i.postHandle(get, new MockHttpServletResponse(), new Object(), b);
		assertThat(a.getModel().get("urlEnvoiPublic")).isEqualTo("/pub/x/envoi");
		assertThat((String) a.getModel().get("jetonPublic")).isNotEqualTo(b.getModel().get("jetonPublic"));
		apres(3);
		assertThat(protection.verifier("x", "formulaire", (String) a.getModel().get("jetonPublic"))).isEmpty();
	}

	@Test
	void get_d_un_widget_sans_chemin_d_envoi_n_a_pas_d_url_d_envoi() throws Exception {
		HandlerInterceptor i = protection.intercepteur("x", LECTURE);
		ModelAndView mav = new ModelAndView("plugins/x/lecture");
		i.postHandle(new MockHttpServletRequest("GET", "/pub/x/l"), new MockHttpServletResponse(), new Object(), mav);
		assertThat(mav.getModel()).containsKey("urlEnvoiPublic");
		assertThat(mav.getModel().get("urlEnvoiPublic")).isNull();
	}

	@Test
	void get_sans_vue_ou_avec_redirection_est_laisse_tel_quel() throws Exception {
		HandlerInterceptor i = protection.intercepteur("x", FORMULAIRE);
		MockHttpServletRequest get = new MockHttpServletRequest("GET", "/pub/x/f");
		i.postHandle(get, new MockHttpServletResponse(), new Object(), null);
		ModelAndView redirection = new ModelAndView("redirect:/ailleurs");
		i.postHandle(get, new MockHttpServletResponse(), new Object(), redirection);
		assertThat(redirection.getModel()).doesNotContainKey("jetonPublic");
	}

	@Test
	void post_accepte_qui_reaffiche_une_vue_recoit_un_jeton_neuf_d_age_minimal_compte_depuis_son_emission()
			throws Exception {
		HandlerInterceptor i = protection.intercepteur("x", FORMULAIRE);
		MockHttpServletRequest requete = post(adresseNeuve(), corps(jetonPret(FORMULAIRE), ""));
		MockHttpServletResponse r = new MockHttpServletResponse();
		assertThat(jouer(FORMULAIRE, requete, r)).isTrue();
		ModelAndView vue = new ModelAndView("plugins/x/vue");
		i.postHandle(requete, r, new Object(), vue);
		assertThat((String) vue.getModel().get("jetonPublic")).isNotBlank();
		assertThat(vue.getModel().get("urlEnvoiPublic")).isEqualTo("/pub/x/envoi");
		// Age minimal compte depuis l'emission : renvoi immediat refuse, apres l'age minimal accepte.
		String neuf = (String) vue.getModel().get("jetonPublic");
		assertThat(protection.verifier("x", "formulaire", neuf)).contains(Refus.TROP_RAPIDE);
		apres(3);
		assertThat(protection.verifier("x", "formulaire", neuf)).isEmpty();
		// Redirection, forward ou absence de vue : rien n'est ajoute.
		ModelAndView redirection = new ModelAndView("redirect:/ailleurs");
		i.postHandle(requete, r, new Object(), redirection);
		assertThat(redirection.getModel()).doesNotContainKey("jetonPublic");
		i.postHandle(requete, r, new Object(), null);
	}

	@Test
	void la_repetition_asynchrone_du_post_n_est_pas_recontrolee() throws Exception {
		HandlerInterceptor i = protection.intercepteur("x", FORMULAIRE);
		MockHttpServletRequest requete = post(adresseNeuve(), "nom=Alice");
		requete.setDispatcherType(jakarta.servlet.DispatcherType.ASYNC);
		MockHttpServletResponse r = new MockHttpServletResponse();
		// Un nouveau passage ASYNC ne consomme aucun quota et ne refuse rien : seul le passage initial est controle.
		for (int n = 0; n < 30; n++) {
			assertThat(i.preHandle(requete, r, new Object())).isTrue();
		}
		assertThat(r.getHeader("X-Widget-Refus")).isNull();
	}

	@Test
	void le_get_n_est_jamais_controle() throws Exception {
		MockHttpServletResponse r = new MockHttpServletResponse();
		assertThat(protection.intercepteur("x", FORMULAIRE).preHandle(new MockHttpServletRequest("GET", "/pub/x/f"), r,
				new Object())).isTrue();
		assertThat(r.getHeader("X-Widget-Refus")).isNull();
	}

	@Test
	void tous_les_refus_sont_effectivement_produits() throws Exception {
		java.util.Set<String> vus = new java.util.TreeSet<>();
		String adresse = adresseNeuve();
		MockHttpServletResponse r = new MockHttpServletResponse();
		jouer(FORMULAIRE, post(adresse, "nom=Alice"), r);
		vus.add(r.getHeader("X-Widget-Refus"));
		r = new MockHttpServletResponse();
		jouer(FORMULAIRE, post(adresse, corps("A".repeat(64), "")), r);
		vus.add(r.getHeader("X-Widget-Refus"));
		String ancien = protection.emettre("x", "formulaire");
		r = new MockHttpServletResponse();
		jouer(FORMULAIRE, post(adresse, corps(ancien, "")), r);
		vus.add(r.getHeader("X-Widget-Refus"));
		apres(7200 + 5);
		r = new MockHttpServletResponse();
		jouer(FORMULAIRE, post(adresse, corps(ancien, "")), r);
		vus.add(r.getHeader("X-Widget-Refus"));
		String bon = jetonPret(FORMULAIRE);
		for (int i = 0; i < 11; i++) {
			r = new MockHttpServletResponse();
			jouer(FORMULAIRE, post(adresse, corps(bon, "")), r);
		}
		vus.add(r.getHeader("X-Widget-Refus"));
		r = new MockHttpServletResponse();
		jouer(FORMULAIRE, post(adresse, corps(bon, "") + "&r=" + "a".repeat(20_000)), r);
		vus.add(r.getHeader("X-Widget-Refus"));
		java.util.Set<String> attendus = new java.util.TreeSet<>();
		for (Refus refus : Refus.values()) {
			attendus.add(refus.code());
		}
		assertThat(vus).isEqualTo(attendus);
	}

	// ---- cle d'adresse et plafond global ----

	@Test
	void cle_d_adresse_normalisee() {
		String a = ProtectionWidgetPublic.cleAdresse("2001:db8:1:2::1");
		assertThat(ProtectionWidgetPublic.cleAdresse("2001:db8:1:2:ffff:eeee:dddd:9")).isEqualTo(a);
		assertThat(ProtectionWidgetPublic.cleAdresse("2001:db8:1:3::1")).isNotEqualTo(a);
		assertThat(ProtectionWidgetPublic.cleAdresse("2001:DB8:1:2::1")).isEqualTo(a);
		assertThat(ProtectionWidgetPublic.cleAdresse("[2001:db8:1:2::1]")).isEqualTo(a);
		assertThat(ProtectionWidgetPublic.cleAdresse("2001:db8:1:2::1%eth0")).isEqualTo(a);
		assertThat(ProtectionWidgetPublic.cleAdresse("fe80::1%eth0")).isEqualTo(ProtectionWidgetPublic.cleAdresse("FE80::1"));
		assertThat(ProtectionWidgetPublic.cleAdresse("::ffff:1.2.3.4")).isEqualTo("1.2.3.4");
		assertThat(ProtectionWidgetPublic.cleAdresse("::FFFF:1.2.3.4")).isEqualTo("1.2.3.4");
		assertThat(ProtectionWidgetPublic.cleAdresse("1.2.3.4")).isEqualTo("1.2.3.4");
		assertThat(ProtectionWidgetPublic.cleAdresse("1.2.3.5")).isNotEqualTo("1.2.3.4");
	}

	@Test
	void adresse_illisible_donne_la_cle_fixe_sans_exception_ni_resolution() {
		for (String illisible : new String[] { null, "", "   ", "pas une adresse", "exemple.invalid", "a:b:zz", "1.2.3",
				"999.1.1.1", ":::::", "[", "%eth0", "x".repeat(500), "2001:db8::1::2" }) {
			assertThat(ProtectionWidgetPublic.cleAdresse(illisible)).as(String.valueOf(illisible)).isEqualTo("inconnue");
		}
	}

	@Test
	void le_quota_est_partage_dans_un_meme_slash_64_pas_entre_deux() {
		for (int i = 0; i < 10; i++) {
			assertThat(protection.prendrePlace("2001:db8:aa:1::" + Integer.toHexString(i + 1), "x", "formulaire")).isEmpty();
		}
		// 11e depuis une AUTRE adresse du meme /64 : refuse.
		assertThat(protection.prendrePlace("2001:db8:aa:1:ffff::7", "x", "formulaire")).isPresent();
		// Un autre /64 n'est pas touche.
		assertThat(protection.prendrePlace("2001:db8:aa:2::1", "x", "formulaire")).isEmpty();
	}

	@Test
	void adresse_mappee_et_ipv4_partagent_le_quota() {
		for (int i = 0; i < 5; i++) {
			assertThat(protection.prendrePlace("1.2.3.4", "x", "formulaire")).isEmpty();
			assertThat(protection.prendrePlace("::ffff:1.2.3.4", "x", "formulaire")).isEmpty();
		}
		assertThat(protection.prendrePlace("1.2.3.4", "x", "formulaire")).isPresent();
		assertThat(protection.prendrePlace("::ffff:1.2.3.4", "x", "formulaire")).isPresent();
	}

	@Test
	void le_plafond_global_bloque_apres_n_envois_d_adresses_differentes_mais_pas_un_autre_widget() {
		ProtectionWidgetPublic p = nouvelle(SECRET, 5);
		for (int i = 0; i < 5; i++) {
			assertThat(p.prendrePlace("10.1.0." + i, "x", "formulaire")).as("envoi " + i).isEmpty();
		}
		Optional<Long> refus = p.prendrePlace("10.1.0.99", "x", "formulaire");
		assertThat(refus).isPresent();
		assertThat(refus.get()).isBetween(1L, 3600L);
		assertThat(p.prendrePlace("10.1.0.100", "x", "autre")).isEmpty();
		assertThat(p.prendrePlace("10.1.0.101", "y", "formulaire")).isEmpty();
		// Le refus global n'a consomme aucune place de l'adresse (atomicite) : apres l'heure, elle repart de zero.
		apres(3600);
		assertThat(p.prendrePlace("10.1.0.99", "x", "formulaire")).isEmpty();
	}

	@Test
	void le_plafond_global_est_applique_par_l_intercepteur_avec_retry_after() throws Exception {
		protection = nouvelle(SECRET, 3);
		String jeton = jetonPret(FORMULAIRE);
		for (int i = 0; i < 3; i++) {
			assertThat(jouer(FORMULAIRE, post(adresseNeuve(), corps(jeton, "")), new MockHttpServletResponse())).isTrue();
		}
		MockHttpServletResponse r = new MockHttpServletResponse();
		assertThat(jouer(FORMULAIRE, post(adresseNeuve(), corps(jeton, "")), r)).isFalse();
		assertRefus(r, Refus.DEBIT);
		assertThat(r.getHeader("Retry-After")).isNotNull();
	}

	@Test
	void x_forwarded_for_envoye_par_le_client_ne_change_pas_la_cle() throws Exception {
		String adresse = adresseNeuve();
		String jeton = jetonPret(FORMULAIRE);
		for (int i = 0; i < 10; i++) {
			MockHttpServletRequest requete = post(adresse, corps(jeton, ""));
			requete.addHeader("X-Forwarded-For", "203.0.113." + i);
			assertThat(jouer(FORMULAIRE, requete, new MockHttpServletResponse())).isTrue();
		}
		MockHttpServletRequest onzieme = post(adresse, corps(jeton, ""));
		onzieme.addHeader("X-Forwarded-For", "198.51.100.77");
		MockHttpServletResponse r = new MockHttpServletResponse();
		assertThat(jouer(FORMULAIRE, onzieme, r)).isFalse();
		assertRefus(r, Refus.DEBIT);
	}

	@Test
	void la_purge_est_limitee_a_une_fois_par_minute_meme_compteur_plein() {
		protection = nouvelle(SECRET, 1_000_000);
		int avant = protection.purgesDuCompteur();
		for (int i = 0; i < ProtectionWidgetPublic.ENTREES_MAX + 5_000; i++) {
			protection.prendrePlace(ipv4(i), "x", "formulaire");
		}
		// Horloge immobile : aucun parcours complet, malgre un compteur plein pendant des milliers d'appels.
		assertThat(protection.purgesDuCompteur()).isEqualTo(avant);
		assertThat(protection.nombreDeCles()).isLessThanOrEqualTo(ProtectionWidgetPublic.ENTREES_MAX);
		apres(61);
		protection.prendrePlace("autre", "x", "formulaire");
		apres(30);
		protection.prendrePlace("autre", "x", "formulaire");
		assertThat(protection.purgesDuCompteur()).isEqualTo(avant + 1);
	}

	// ---- 2e vague : le limiteur ne cree ni ne modifie rien tant qu'un envoi n'est pas accepte par TOUS les plafonds ----

	@Test
	void un_refus_ne_cree_aucune_entree_meme_sous_une_inondation_d_adresses_neuves() {
		ProtectionWidgetPublic p = nouvelle(SECRET, 10, 5, 30);
		for (int i = 0; i < 5; i++) {
			assertThat(p.prendrePlace(ipv4(i), "x", "formulaire")).isEmpty();
		}
		int adresses = p.nombreDeCles();
		int globaux = p.nombreDeGlobaux();
		assertThat(adresses).isEqualTo(5);
		assertThat(globaux).isEqualTo(1);
		for (int i = 1000; i < 21_000; i++) {
			assertThat(p.prendrePlace(ipv4(i), "x", "formulaire")).as("adresse neuve " + i).isPresent();
		}
		assertThat(p.nombreDeCles()).isEqualTo(adresses);
		assertThat(p.nombreDeGlobaux()).isEqualTo(globaux);
		assertThat(p.compteGlobal("x", "formulaire")).isEqualTo(5);
	}

	@Test
	void le_compteur_global_d_un_autre_widget_n_est_jamais_evince_par_les_adresses() {
		// Plafond global 20 : 999 widgets x 20 envois d'adresses distinctes depassent largement la table des adresses.
		ProtectionWidgetPublic p = nouvelle(SECRET, 10, 20, 30);
		for (int i = 0; i < 19; i++) {
			assertThat(p.prendrePlace("10.9.0." + i, "x", "autre")).isEmpty();
		}
		int n = 0;
		for (int w = 0; w < 999; w++) {
			for (int i = 0; i < 20; i++) {
				assertThat(p.prendrePlace(ipv4(n++), "x", "w" + w)).isEmpty();
			}
		}
		assertThat(p.nombreDeCles()).isLessThanOrEqualTo(ProtectionWidgetPublic.ENTREES_MAX);
		assertThat(p.compteGlobal("x", "autre")).isEqualTo(19);
		assertThat(p.prendrePlace("10.9.1.1", "x", "autre")).isEmpty(); // 20e
		assertThat(p.prendrePlace("10.9.1.2", "x", "autre")).isPresent(); // 21e : le plafond n'a pas ete oublie
	}

	@Test
	void la_table_des_compteurs_globaux_est_bornee_et_refuse_ferme_au_dela() {
		ProtectionWidgetPublic p = nouvelle(SECRET, 10, 200, 30);
		for (int w = 0; w < 1000; w++) {
			assertThat(p.prendrePlace("10.8.0.1", "x", "w" + w)).as("widget " + w).isEmpty();
		}
		assertThat(p.nombreDeGlobaux()).isEqualTo(1000);
		Optional<Long> refus = p.prendrePlace("10.8.0.1", "x", "widget-de-trop");
		assertThat(refus).isPresent();
		assertThat(p.nombreDeGlobaux()).isEqualTo(1000);
		assertThat(p.prendrePlace("10.8.0.2", "x", "w0")).isEmpty(); // un widget deja connu reste servi
	}

	@Test
	void refus_global_ne_consomme_aucune_place_de_l_adresse() {
		// Reste dans l'heure. Limite adresse 10, plafond global 12.
		ProtectionWidgetPublic p = nouvelle(SECRET, 10, 12, 30);
		for (int i = 0; i < 9; i++) {
			assertThat(p.prendrePlace("10.5.0.1", "x", "formulaire")).isEmpty();
		}
		for (int i = 0; i < 3; i++) {
			assertThat(p.prendrePlace("10.5.0." + (10 + i), "x", "formulaire")).isEmpty();
		}
		assertThat(p.compteGlobal("x", "formulaire")).isEqualTo(12);
		assertThat(p.prendrePlace("10.5.0.1", "x", "formulaire")).isPresent(); // refus GLOBAL
		assertThat(p.compteAdresse("10.5.0.1", "x", "formulaire")).as("il reste exactement 1 place").isEqualTo(9);
		assertThat(p.compteGlobal("x", "formulaire")).isEqualTo(12);
	}

	@Test
	void refus_par_adresse_ne_consomme_aucune_place_globale() {
		ProtectionWidgetPublic p = nouvelle(SECRET, 10, 12, 30);
		for (int i = 0; i < 10; i++) {
			assertThat(p.prendrePlace("10.5.1.1", "x", "formulaire")).isEmpty();
		}
		assertThat(p.compteGlobal("x", "formulaire")).isEqualTo(10);
		assertThat(p.prendrePlace("10.5.1.1", "x", "formulaire")).isPresent(); // refus PAR ADRESSE
		assertThat(p.compteGlobal("x", "formulaire")).as("N-1 places restantes : 2 sur 12").isEqualTo(10);
		assertThat(p.prendrePlace("10.5.1.2", "x", "formulaire")).isEmpty();
		assertThat(p.prendrePlace("10.5.1.3", "x", "formulaire")).isEmpty();
		assertThat(p.prendrePlace("10.5.1.4", "x", "formulaire")).isPresent();
	}

	@Test
	void plafond_par_bloc_48_ipv6_applique_avec_les_autres_sans_toucher_l_ipv4() {
		ProtectionWidgetPublic p = nouvelle(SECRET, 10, 200, 4);
		for (int i = 0; i < 4; i++) { // quatre /64 differents du meme /48
			assertThat(p.prendrePlace("2001:db8:1:" + i + "::1", "x", "formulaire")).as("envoi " + i).isEmpty();
		}
		assertThat(p.compteBloc("2001:db8:1:77::1", "x", "formulaire")).isEqualTo(4);
		assertThat(p.prendrePlace("2001:db8:1:99::1", "x", "formulaire")).isPresent();
		// Atomicite : le refus du bloc n'a consomme ni place globale ni place d'adresse, et n'a rien cree.
		assertThat(p.compteGlobal("x", "formulaire")).isEqualTo(4);
		assertThat(p.compteAdresse("2001:db8:1:99::1", "x", "formulaire")).isZero();
		assertThat(p.nombreDeCles()).isEqualTo(4);
		// Un autre /48, un autre widget, et l'IPv4 (pas de niveau intermediaire) ne sont pas touches.
		assertThat(p.prendrePlace("2001:db8:2::1", "x", "formulaire")).isEmpty();
		assertThat(p.prendrePlace("2001:db8:1:99::1", "x", "autre")).isEmpty();
		for (int i = 0; i < 10; i++) {
			assertThat(p.prendrePlace("192.0.2." + i, "x", "formulaire")).isEmpty();
		}
		assertThat(p.nombreDeBlocs()).isEqualTo(3);
	}

	@Test
	void le_plafond_global_journalise_un_avertissement_au_plus_une_fois_par_minute_et_par_widget() {
		ch.qos.logback.classic.Logger journal = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory
			.getLogger(ProtectionWidgetPublic.class);
		ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> capture = new ch.qos.logback.core.read.ListAppender<>();
		capture.start();
		journal.addAppender(capture);
		try {
			ProtectionWidgetPublic p = nouvelle(SECRET, 10, 2, 30);
			p.prendrePlace("10.4.0.1", "x", "formulaire");
			p.prendrePlace("10.4.0.2", "x", "formulaire");
			for (int i = 0; i < 5; i++) {
				p.prendrePlace("10.4.1." + i, "x", "formulaire");
			}
			assertThat(avertissements(capture)).hasSize(1);
			assertThat(avertissements(capture).get(0)).contains("plafond global atteint pour x:formulaire")
				.doesNotContain("10.4.");
			apres(30);
			p.prendrePlace("10.4.2.1", "x", "formulaire");
			assertThat(avertissements(capture)).hasSize(1);
			apres(31);
			p.prendrePlace("10.4.2.2", "x", "formulaire");
			assertThat(avertissements(capture)).hasSize(2);
			p.prendrePlace("10.4.3.1", "x", "autre");
			p.prendrePlace("10.4.3.2", "x", "autre");
			p.prendrePlace("10.4.3.3", "x", "autre");
			assertThat(avertissements(capture)).hasSize(3);
		}
		finally {
			journal.detachAppender(capture);
		}
	}

	private static List<String> avertissements(ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> capture) {
		return capture.list.stream().filter(e -> e.getLevel() == ch.qos.logback.classic.Level.WARN)
			.map(e -> e.getFormattedMessage()).filter(m -> m.contains("plafond global")).toList();
	}

	@Test
	void formes_litterales_limites_et_noms_donnent_la_cle_fixe() {
		// InetAddress.ofLiteral : jamais de resolution de nom. Avec getByName, "999.1.1.1" et ".:" partiraient au
		// resolveur ; ici ils sont refuses comme litteraux invalides.
		for (String illisible : new String[] { "999.1.1.1", ".:", "exemple.com", "a".repeat(200), "1:2:3:4:5:6:7:8:9",
				"256.256.256.256", "::g" }) {
			assertThat(ProtectionWidgetPublic.cleAdresse(illisible)).as(illisible).isEqualTo("inconnue");
		}
	}

	@Test
	void forme_hexadecimale_mappee_et_octets_hauts() {
		assertThat(ProtectionWidgetPublic.cleAdresse("::ffff:0102:0304")).isEqualTo("1.2.3.4");
		assertThat(ProtectionWidgetPublic.cleAdresse("fe80:ffff:ffff:ffff::1")).isEqualTo("v6/fe80:ffff:ffff:ffff");
		assertThat(ProtectionWidgetPublic.cleAdresse("fe80:ffff:ffff:ffff:8000::2")).isEqualTo("v6/fe80:ffff:ffff:ffff");
		assertThat(ProtectionWidgetPublic.cleAdresse("2001:db8:1:2::1")).isEqualTo("v6/2001:0db8:0001:0002");
	}

	// NOTE : la comparaison du HMAC se fait par MessageDigest.isEqual (temps constant) ; ce caractere n'est PAS teste
	// directement (un test de temps serait fragile) : seul le resultat l'est (chaque_octet_de_la_signature_compte).

}
