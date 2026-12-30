package com.logicielpourtous.site.features.ui;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.role.RoleRepository;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;
import com.logicielpourtous.site.support.ComptesDeTest;

/** La barre commune greffée sur les quatre anciens gabarits (public, intranet, administration, espace). */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class BarreAnciensGabaritsTest {

	@DynamicPropertySource
	static void proprietes(DynamicPropertyRegistry registre) {
		registre.add("app.plateforme.actif", () -> "true");
		registre.add("app.plateforme.signature-obligatoire", () -> "false");
	}

	@Autowired
	private MockMvc mvc;

	@Autowired
	private TenantRepository tenantRepository;

	@Autowired
	private RoleRepository roleRepository;

	@Autowired
	private UserRepository userRepository;

	private String page(String chemin, RequestPostProcessor identite) throws Exception {
		var requete = identite == null ? get(chemin) : get(chemin).with(identite);
		return mvc.perform(requete).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
	}

	private static int occurrences(String texte, String motif) {
		int n = 0;
		for (int i = texte.indexOf(motif); i >= 0; i = texte.indexOf(motif, i + motif.length())) {
			n++;
		}
		return n;
	}

	private static void assertBarreSurAncienGabarit(String html) {
		assertThat(html).containsPattern("<body[^>]*avec-barre").contains("socle-topbar").doesNotContain("navbar-dark")
				.doesNotContain("/css/socle.css").contains("/css/barre.css").contains("/css/theme.css");
		assertThat(occurrences(html, "class=\"socle-topbar\"")).as("une seule barre").isEqualTo(1);
		assertThat(html).contains("/css/polices.css").contains("/css/pont-theme.css");
		assertThat(html.indexOf("/css/pont-theme.css")).as("pont-theme.css apres style.css")
				.isGreaterThan(html.indexOf("/css/style.css"));
		assertThat(html.indexOf("/css/style.css")).isGreaterThanOrEqualTo(0);
	}

	@Test
	void public_visiteurVoitLeMenuDuSiteEtSeConnecter() throws Exception {
		String html = page("/", null);
		assertThat(html).contains("socle-topbar").contains("Se connecter").doesNotContain("navbar-dark");
		assertThat(html).containsPattern("<body[^>]*avec-barre").contains("/css/barre.css").contains("/css/theme.css")
				.doesNotContain("/css/socle.css");
		assertThat(occurrences(html, "class=\"socle-topbar\"")).isEqualTo(1);
		assertThat(html).contains("/css/polices.css").contains("/css/pont-theme.css");
		assertThat(html.indexOf("/css/pont-theme.css")).isGreaterThan(html.indexOf("/css/style.css"));
		assertThat(html.indexOf("/css/style.css")).isGreaterThanOrEqualTo(0);
	}

	@Test
	void public_visiteurVoitLeLienDInscription() throws Exception {
		String html = page("/", null);
		assertThat(html).containsPattern("<a[^>]*href=\"/register\"[^>]*>\\s*S(')|(&#39;)enregistrer".replace("S(')|(&#39;)", "S(?:'|&#39;)"));
	}

	@Test
	void public_menuReplieSurMobile() throws Exception {
		String html = page("/", null);
		var m = java.util.regex.Pattern.compile("<button[^>]*data-bs-toggle=\"collapse\"[^>]*>").matcher(html);
		assertThat(m.find()).as("bouton de repli").isTrue();
		String bouton = m.group();
		assertThat(bouton).contains("d-md-none").contains("aria-expanded=\"false\"").contains("aria-label=\"");
		var cible = java.util.regex.Pattern.compile("aria-controls=\"([^\"]+)\"").matcher(bouton);
		assertThat(cible.find()).isTrue();
		assertThat(html).containsPattern("id=\"" + cible.group(1) + "\"[^>]*class=\"[^\"]*collapse|class=\"[^\"]*collapse[^\"]*\"[^>]*id=\"" + cible.group(1) + "\"");
	}

	@Test
	void barreCss_decaleLEnteteCollantDeLEditeur() throws Exception {
		String css = new String(new org.springframework.core.io.ClassPathResource("static/css/barre.css")
				.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
		assertThat(css).contains("body.avec-barre .editor-topbar { top: var(--socle-topbar-hauteur, 46px); }");
	}

	@Test
	void public_connecteVoitMenuDuSiteEtEspaces() throws Exception {
		String html = page("/blog", user(compte("CLIENT")));
		assertThat(html).contains("Espaces").contains("Mon compte").contains("socle-menu-module");
		assertThat(occurrences(html, "bootstrap.bundle")).as("un seul Bootstrap JS").isEqualTo(1);
		assertThat(occurrences(html, "bootstrap.min.css")).as("un seul Bootstrap CSS").isEqualTo(1);
		assertThat(occurrences(html, "class=\"socle-topbar\"")).isEqualTo(1);
	}

	@Test
	void connecte_boutonsEspacesEtCompteOntUnNomAccessible() throws Exception {
		String html = page("/blog", user(compte("CLIENT")));
		assertThat(html).containsPattern("<button[^>]*aria-label=\"Espaces\"")
				.containsPattern("<button[^>]*aria-label=\"Menu du compte[^\"]*\"");
	}

	@Test
	void public_connecte_menuEspacesContientUnLienVersAccueil() throws Exception {
		String html = page("/", user(compte("CLIENT")));
		assertThat(html).containsPattern("<a class=\"dropdown-item\" href=\"/accueil\"");
	}

	@Test
	void barreCss_alignePuisNeDeplieQuAuClicLesMenusEspacesEtCompte() throws Exception {
		String css = new String(new org.springframework.core.io.ClassPathResource("static/css/barre.css")
				.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
		assertThat(css).contains(".socle-topbar .socle-compte .dropdown-menu").contains("right: 0; left: auto")
				.contains(".socle-topbar .socle-espaces:hover > .dropdown-menu:not(.show)")
				.contains(".socle-topbar .socle-compte:hover > .dropdown-menu:not(.show)");
	}

	@Test
	void intra_afficheLaBarre() throws Exception {
		String html = page("/intra/customers", user(compte("ADMIN")));
		assertBarreSurAncienGabarit(html);
		assertThat(html).contains("intra-topnav");
	}

	@Test
	void admin_afficheLaBarre() throws Exception {
		assertBarreSurAncienGabarit(page("/admin/sso-config", user(compte("ADMIN"))));
	}

	@Test
	void espace_afficheLaBarre() throws Exception {
		String html = page("/espace/profile", user(compte("CLIENT")));
		assertBarreSurAncienGabarit(html);
		assertThat(html).contains("espace-topnav").contains("href=\"/espace/profile\"");
	}

	@Test
	void apparence_pageDuSocleChargeLesPolicesEtLePont() throws Exception {
		String html = page("/admin/apparence", user(compte("ADMIN")));
		assertThat(html).contains("/css/polices.css").contains("/css/socle.css").contains("/css/pont-theme.css");
		assertThat(html.indexOf("/css/pont-theme.css")).as("pont-theme.css charge apres socle.css")
				.isGreaterThan(html.indexOf("/css/socle.css"));
	}

	private CustomUserDetails compte(String role) {
		Tenant tenant = new Tenant();
		tenant.setName("Test Tenant");
		tenant.setSchemaName("test_tenant_" + UUID.randomUUID());
		tenant = tenantRepository.save(tenant);

		User user = new User();
		user.setEmail("ancien-gabarit-" + UUID.randomUUID() + "@logicielpourtous.com");
		user.setPassword("test");
		user.setFullName("Test " + role);
		user.setActive(true);
		user.setTenant(tenant);
		Role r = roleRepository.findByName(role).orElseGet(() -> roleRepository.save(new Role(role, role, "ESN")));
		user.setRoles(new java.util.HashSet<>(Set.of(r)));
		return ComptesDeTest.persister(new CustomUserDetails(userRepository.saveAndFlush(user)));
	}
}
