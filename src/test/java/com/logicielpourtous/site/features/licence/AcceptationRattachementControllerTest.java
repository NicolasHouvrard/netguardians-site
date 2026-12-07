package com.logicielpourtous.site.features.licence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.config.CompteUniqueLogoutHandler;
import com.logicielpourtous.site.features.auth.CustomUserDetailsService;
import com.logicielpourtous.site.features.commun.ComptesIdentites;
import com.logicielpourtous.site.features.commun.ServerRole;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.support.TenantsDeTest;

/**
 * Page d'acceptation d'un rattachement ({@code /compte/acceptation/{jeton}}) : vraie chaine web, vraie base,
 * transaction annulee en fin de test.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AcceptationRattachementControllerTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private CompteLicenceRepository compteLicenceRepository;
    @Autowired private LicenceServeurRepository licenceServeurRepository;
    @Autowired private IdentiteCompteRepository identiteCompteRepository;
    @Autowired private RattachementCompteRepository rattachementCompteRepository;
    @Autowired private ComptesIdentites comptesIdentites;
    @Autowired private CustomUserDetailsService userDetailsService;
    @Autowired private TenantRepository tenantRepository;

    /** Le code teste rattache les comptes qu'il cree au tenant du serveur : il en faut un, meme sur une base vide. */
    @BeforeEach
    void tenantDuServeur() {
        TenantsDeTest.premier(tenantRepository);
    }

    /** Rattachement en attente et son jeton en clair, avec le compte (sans droit) de la personne concernee. */
    private record Cas(RattachementCompte rattachement, String jeton, UserDetails personne) {
    }

    @Test
    void la_personne_concernee_voit_la_demande_puis_accepte() throws Exception {
        Cas cas = demande(Instant.now().plus(Duration.ofDays(7)));

        mockMvc.perform(get(page(cas)).with(user(cas.personne())).session(parAuthelia()))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", Matchers.containsString("no-store")))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .string(Matchers.allOf(Matchers.containsString("acme.exemple.test"),
                                Matchers.containsString("&lt;b&gt;Acme&lt;/b&gt; &amp; Cie"),
                                Matchers.matchesPattern("(?s).*acme\\.exemple\\.test.*déclarée par ce serveur.*"
                                        + "« &lt;b&gt;Acme.*"),
                                Matchers.not(Matchers.containsString("<b>Acme</b>")),
                                Matchers.containsString("/accepter"), Matchers.containsString("/refuser"))));

        mockMvc.perform(post(page(cas) + "/accepter").with(user(cas.personne())).with(csrf()).session(parAuthelia()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/compte/acceptation?resultat=acceptee"));

        RattachementCompte apres = relire(cas);
        assertThat(apres.getEtat()).isEqualTo(RattachementCompte.Etat.EN_ATTENTE_ACTIVATION);
        assertThat(apres.getDecideA()).isNotNull();
        assertThat(apres.getJetonHash()).isNull();
    }

    @Test
    void la_personne_concernee_accepte() throws Exception {
        Cas cas = demande(Instant.now().plus(Duration.ofDays(7)));
        mockMvc.perform(post(page(cas) + "/accepter").with(user(cas.personne())).with(csrf()).session(parAuthelia()))
                .andExpect(redirectedUrl("/compte/acceptation?resultat=acceptee"));
        assertThat(relire(cas).getEtat()).isEqualTo(RattachementCompte.Etat.EN_ATTENTE_ACTIVATION);

        mockMvc.perform(get("/compte/acceptation").param("resultat", "acceptee").with(user(cas.personne()))
                        .session(parAuthelia()))
                .andExpect(status().isOk());
    }

    @Test
    void la_personne_concernee_refuse() throws Exception {
        Cas cas = demande(Instant.now().plus(Duration.ofDays(7)));
        mockMvc.perform(post(page(cas) + "/refuser").with(user(cas.personne())).with(csrf()).session(parAuthelia()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/compte/acceptation?resultat=refusee"));

        RattachementCompte apres = relire(cas);
        assertThat(apres.getEtat()).isEqualTo(RattachementCompte.Etat.REFUSE);
        assertThat(apres.getDecideA()).isNotNull();
        assertThat(apres.getJetonHash()).isNull();
    }

    @Test
    void un_tiers_connecte_ne_peut_ni_voir_ni_accepter() throws Exception {
        Cas cas = demande(Instant.now().plus(Duration.ofDays(7)));
        String introuvable = corps(get("/compte/acceptation/" + jetonAleatoire()).with(user(cas.personne()))
                .session(parAuthelia()), 404);

        // Lien transfere : une autre personne connectee par Authelia, sans droit.
        UserDetails tiers = compteSansDroit("tiers-" + UUID.randomUUID() + "@exemple.test");
        assertThat(corps(get(page(cas)).with(user(tiers)).session(parAuthelia()), 404)).isEqualTo(introuvable);
        assertThat(corps(post(page(cas) + "/accepter").with(user(tiers)).with(csrf()).session(parAuthelia()), 404))
                .isEqualTo(introuvable);
        assertThat(corps(post(page(cas) + "/refuser").with(user(tiers)).with(csrf()).session(parAuthelia()), 404))
                .isEqualTo(introuvable);

        // La bonne personne, mais une session qui n'a pas ete ouverte par Authelia.
        assertThat(corps(get(page(cas)).with(user(cas.personne())).session(new MockHttpSession()), 404))
                .isEqualTo(introuvable);
        assertThat(corps(post(page(cas) + "/accepter").with(user(cas.personne())).with(csrf())
                .session(new MockHttpSession()), 404)).isEqualTo(introuvable);

        RattachementCompte apres = relire(cas);
        assertThat(apres.getEtat()).isEqualTo(RattachementCompte.Etat.EN_ATTENTE_ACCEPTATION);
        assertThat(apres.getJetonHash()).isEqualTo(LicenceCles.hash(cas.jeton()));
        assertThat(apres.getDecideA()).isNull();
    }

    @Test
    void un_visiteur_anonyme_est_envoye_a_la_connexion() throws Exception {
        Cas cas = demande(Instant.now().plus(Duration.ofDays(7)));
        mockMvc.perform(get(page(cas))).andExpect(redirectedUrl("/login"));
        mockMvc.perform(post(page(cas) + "/accepter").with(csrf())).andExpect(redirectedUrl("/login"));
        assertThat(relire(cas).getEtat()).isEqualTo(RattachementCompte.Etat.EN_ATTENTE_ACCEPTATION);
    }

    @Test
    void un_jeton_rejoue_ou_expire_ne_fait_rien() throws Exception {
        Cas cas = demande(Instant.now().plus(Duration.ofDays(7)));
        String introuvable = corps(get("/compte/acceptation/" + jetonAleatoire()).with(user(cas.personne()))
                .session(parAuthelia()), 404);
        mockMvc.perform(post(page(cas) + "/accepter").with(user(cas.personne())).with(csrf()).session(parAuthelia()))
                .andExpect(status().is3xxRedirection());

        // Rejeu : le lien deja utilise ne vaut plus rien, ni pour voir ni pour changer d'avis.
        assertThat(corps(get(page(cas)).with(user(cas.personne())).session(parAuthelia()), 404))
                .isEqualTo(introuvable);
        assertThat(corps(post(page(cas) + "/refuser").with(user(cas.personne())).with(csrf()).session(parAuthelia()),
                404)).isEqualTo(introuvable);
        assertThat(corps(post(page(cas) + "/accepter").with(user(cas.personne())).with(csrf()).session(parAuthelia()),
                404)).isEqualTo(introuvable);
        assertThat(relire(cas).getEtat()).isEqualTo(RattachementCompte.Etat.EN_ATTENTE_ACTIVATION);

        // Expire (date passee, pas encore balaye par le planificateur) : rien ne change.
        Cas expire = demande(Instant.now().minus(Duration.ofMinutes(1)));
        assertThat(corps(get(page(expire)).with(user(expire.personne())).session(parAuthelia()), 404))
                .isEqualTo(introuvable);
        assertThat(corps(post(page(expire) + "/accepter").with(user(expire.personne())).with(csrf())
                .session(parAuthelia()), 404)).isEqualTo(introuvable);
        assertThat(relire(expire).getEtat()).isEqualTo(RattachementCompte.Etat.EN_ATTENTE_ACCEPTATION);
        assertThat(relire(expire).getDecideA()).isNull();

        // Refuse puis rejoue en acceptation : refuse reste refuse.
        Cas refuse = demande(Instant.now().plus(Duration.ofDays(7)));
        mockMvc.perform(post(page(refuse) + "/refuser").with(user(refuse.personne())).with(csrf())
                .session(parAuthelia())).andExpect(status().is3xxRedirection());
        assertThat(corps(post(page(refuse) + "/accepter").with(user(refuse.personne())).with(csrf())
                .session(parAuthelia()), 404)).isEqualTo(introuvable);
        assertThat(relire(refuse).getEtat()).isEqualTo(RattachementCompte.Etat.REFUSE);
    }

    @Test
    void un_jeton_inconnu_donne_la_meme_reponse_qu_un_jeton_expire() throws Exception {
        Cas expire = demande(Instant.now().minus(Duration.ofHours(1)));
        String reponseExpire = corps(get(page(expire)).with(user(expire.personne())).session(parAuthelia()), 404);
        for (String jeton : List.of(jetonAleatoire(), "abc", "x".repeat(300), "a.b")) {
            assertThat(corps(get("/compte/acceptation/" + jeton).with(user(expire.personne())).session(parAuthelia()),
                    404)).as(jeton).isEqualTo(reponseExpire);
        }
        // Autre etat que l'attente (suspendu) avec un jeton encore present : meme reponse.
        Cas suspendu = demande(Instant.now().plus(Duration.ofDays(7)));
        suspendu.rattachement().setEtat(RattachementCompte.Etat.SUSPENDU);
        rattachementCompteRepository.saveAndFlush(suspendu.rattachement());
        assertThat(corps(get(page(suspendu)).with(user(suspendu.personne())).session(parAuthelia()), 404))
                .isEqualTo(reponseExpire);
    }

    @Test
    void les_post_exigent_csrf() throws Exception {
        Cas cas = demande(Instant.now().plus(Duration.ofDays(7)));
        mockMvc.perform(post(page(cas) + "/accepter").with(user(cas.personne())).session(parAuthelia()))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(page(cas) + "/refuser").with(user(cas.personne())).with(csrf().useInvalidToken())
                .session(parAuthelia()))
                .andExpect(status().isForbidden());
        RattachementCompte apres = relire(cas);
        assertThat(apres.getEtat()).isEqualTo(RattachementCompte.Etat.EN_ATTENTE_ACCEPTATION);
        assertThat(apres.getJetonHash()).isEqualTo(LicenceCles.hash(cas.jeton()));
    }

    @Test
    void la_page_n_existe_pas_hors_du_Maitre() {
        new ApplicationContextRunner().withUserConfiguration(AcceptationRattachementController.class)
                .withBean(RattachementCompteRepository.class, () -> org.mockito.Mockito.mock(RattachementCompteRepository.class))
                .withBean(IdentiteCompteRepository.class, () -> org.mockito.Mockito.mock(IdentiteCompteRepository.class))
                .withBean(LicenceServeurRepository.class, () -> org.mockito.Mockito.mock(LicenceServeurRepository.class))
                .withPropertyValues("app.role=CLIENT")
                .run(c -> assertThat(c).doesNotHaveBean(AcceptationRattachementController.class));
    }

    // ── utilitaires ──────────────────────────────────────────────────────────

    private static String page(Cas cas) {
        return "/compte/acceptation/" + cas.jeton();
    }

    private static MockHttpSession parAuthelia() {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(CompteUniqueLogoutHandler.COMPTE_UNIQUE, Boolean.TRUE);
        return session;
    }

    private static String jetonAleatoire() {
        return LicenceCles.generate();
    }

    /** Corps de la reponse (statut verifie), sans le jeton CSRF de la page, qui change a chaque requete. */
    private String corps(MockHttpServletRequestBuilder requete, int statut) throws Exception {
        String html = mockMvc.perform(requete).andExpect(status().is(statut))
                .andReturn().getResponse().getContentAsString();
        return html.replaceAll("<meta name=\"_csrf\"[^>]*>", "")
                .replaceAll("<input type=\"hidden\" name=\"_csrf\"[^>]*>", "");
    }

    private RattachementCompte relire(Cas cas) {
        return rattachementCompteRepository.findById(cas.rattachement().getId()).orElseThrow();
    }

    private UserDetails compteSansDroit(String email) {
        comptesIdentites.assurerCompteLocal(email, "Personne");
        return userDetailsService.loadUserByUsername(email);
    }

    private Cas demande(Instant expireA) {
        String email = "personne-" + UUID.randomUUID() + "@exemple.test";
        IdentiteCompte identite = new IdentiteCompte();
        identite.setEmail(email);
        identite = identiteCompteRepository.saveAndFlush(identite);
        UserDetails personne = compteSansDroit(email);

        String jeton = LicenceCles.generate();
        RattachementCompte r = new RattachementCompte();
        r.setIdentiteId(identite.getId());
        r.setLicenceServeurId(serveur().getId());
        r.setSocieteIdServeur(42L);
        r.setRole("COLLABORATEUR");
        r.setNomSociete("<b>Acme</b> & Cie");
        r.setEtat(RattachementCompte.Etat.EN_ATTENTE_ACCEPTATION);
        r.setJetonHash(LicenceCles.hash(jeton));
        r.setExpireA(expireA);
        return new Cas(rattachementCompteRepository.saveAndFlush(r), jeton, personne);
    }

    private LicenceServeur serveur() {
        CompteLicence c = new CompteLicence();
        c.setLogin("compte-licence-" + UUID.randomUUID());
        c.setMotDePasseHash("x");
        c.setTypeAbonnement(CompteLicence.TypeAbonnement.ILLIMITE);
        c.setFrequence(CompteLicence.Frequence.MENSUEL);
        c.setNombreServeursAutorises(5);
        c.setActif(true);
        c = compteLicenceRepository.save(c);
        LicenceServeur s = new LicenceServeur();
        s.setCompteId(c.getId());
        s.setRole(ServerRole.CLIENT);
        s.setIdentifiantInstallationStable(UUID.randomUUID().toString());
        s.setStatut(LicenceServeur.LicenceServeurStatut.ACTIF);
        s.setUrlPublique("https://acme.exemple.test");
        return licenceServeurRepository.save(s);
    }
}
