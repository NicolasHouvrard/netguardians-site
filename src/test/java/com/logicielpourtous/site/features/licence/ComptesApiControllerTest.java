package com.logicielpourtous.site.features.licence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.logicielpourtous.site.features.commun.DemandeCreation;
import com.logicielpourtous.site.features.commun.ResultatCreation;
import com.logicielpourtous.site.features.commun.ResultatCreation.Statut;
import com.logicielpourtous.site.features.commun.ServerRole;

/** {@code POST /api/licence/comptes} et {@code GET /api/licence/comptes/{id}} : creation de comptes par un serveur enrole. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ComptesApiControllerTest {

    private static final String CORPS_VALIDE = "{\"email\":\"alice@exemple.test\",\"nom\":\"Alice\",\"societeId\":42,\"role\":\"EMPLOYE\"}";

    @Autowired private MockMvc mockMvc;
    @Autowired private CompteLicenceRepository compteLicenceRepository;
    @Autowired private LicenceServeurRepository licenceServeurRepository;
    @Autowired private IdentiteCompteRepository identiteCompteRepository;
    @Autowired private RattachementCompteRepository rattachementCompteRepository;
    @MockitoBean private CreationCompteService service;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean private LicenceServeurRepository serveursEspion;

    private final ObjectMapper json = new ObjectMapper();

    @Test
    void sans_cle_api_la_route_est_refusee() throws Exception {
        mockMvc.perform(post("/api/licence/comptes").contentType(MediaType.APPLICATION_JSON).content(CORPS_VALIDE))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/licence/comptes/1")).andExpect(status().isUnauthorized());
        verify(service, never()).demanderCreation(any(), any());
    }

    @Test
    void une_cle_valide_cree_et_renvoie_le_statut() throws Exception {
        LicenceServeur serveur = serveur(LicenceServeur.LicenceServeurStatut.ACTIF);
        when(service.demanderCreation(any(), any())).thenReturn(new ResultatCreation(Statut.INVITATION_ENVOYEE, 7L));

        MvcResult r = mockMvc.perform(poster(serveur.getId(), CORPS_VALIDE))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andReturn();

        JsonNode corps = json.readTree(r.getResponse().getContentAsString());
        assertThat(corps.path("statut").asText()).isEqualTo("INVITATION_ENVOYEE");
        assertThat(corps.path("rattachementId").asLong()).isEqualTo(7L);
        verify(service).demanderCreation(serveur.getId(),
                new DemandeCreation("alice@exemple.test", "Alice", 42L, "EMPLOYE"));
    }

    @Test
    void le_libelle_de_la_societe_est_transmis_au_service() throws Exception {
        LicenceServeur serveur = serveur(LicenceServeur.LicenceServeurStatut.ACTIF);
        when(service.demanderCreation(any(), any())).thenReturn(new ResultatCreation(Statut.ACCEPTATION_DEMANDEE, 7L));
        String corps = "{\"email\":\"alice@exemple.test\",\"nom\":\"Alice\",\"societeId\":42,\"role\":\"EMPLOYE\","
                + "\"nomSociete\":\"Acme & Cie <SARL>\"}";

        mockMvc.perform(poster(serveur.getId(), corps)).andExpect(status().isOk());

        verify(service).demanderCreation(serveur.getId(),
                new DemandeCreation("alice@exemple.test", "Alice", 42L, "EMPLOYE", "Acme & Cie <SARL>"));
    }

    @Test
    void le_serveur_appelant_vient_du_principal_pas_du_corps() throws Exception {
        LicenceServeur serveur = serveur(LicenceServeur.LicenceServeurStatut.ACTIF);
        LicenceServeur autre = serveur(LicenceServeur.LicenceServeurStatut.ACTIF);
        when(service.demanderCreation(any(), any())).thenReturn(new ResultatCreation(Statut.DEJA_ACTIF, 3L));

        // Un champ licenceServeurId dans le corps est un champ inconnu : refuse, le service n'est pas appele.
        String piege = "{\"email\":\"alice@exemple.test\",\"nom\":\"Alice\",\"societeId\":42,\"role\":\"EMPLOYE\","
                + "\"licenceServeurId\":" + autre.getId() + "}";
        mockMvc.perform(poster(serveur.getId(), piege)).andExpect(status().isBadRequest());
        verify(service, never()).demanderCreation(any(), any());

        // Corps valide : le service recoit toujours le serveur du principal.
        mockMvc.perform(poster(serveur.getId(), CORPS_VALIDE)).andExpect(status().isOk());
        verify(service).demanderCreation(anyLong(), any());
        verify(service, never()).demanderCreation(autre.getId(), new DemandeCreation("alice@exemple.test", "Alice", 42L, "EMPLOYE"));
        verify(service).demanderCreation(serveur.getId(), new DemandeCreation("alice@exemple.test", "Alice", 42L, "EMPLOYE"));
    }

    @Test
    void un_serveur_revoque_ou_inconnu_est_refuse() throws Exception {
        LicenceServeur revoque = serveur(LicenceServeur.LicenceServeurStatut.REVOQUE);
        mockMvc.perform(poster(revoque.getId(), CORPS_VALIDE)).andExpect(status().isForbidden());
        mockMvc.perform(poster(Long.MAX_VALUE, CORPS_VALIDE)).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/licence/comptes/1").with(authentication(principal(revoque.getId()))))
                .andExpect(status().isForbidden());
        verify(service, never()).demanderCreation(any(), any());
    }

    @Test
    void statut_d_un_rattachement_du_serveur_appelant() throws Exception {
        LicenceServeur serveur = serveur(LicenceServeur.LicenceServeurStatut.ACTIF);
        RattachementCompte rattachement = rattachement(serveur, RattachementCompte.Etat.EN_ATTENTE_ACCEPTATION);

        MvcResult r = mockMvc.perform(get("/api/licence/comptes/" + rattachement.getId())
                        .with(authentication(principal(serveur.getId()))))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andReturn();
        JsonNode corps = json.readTree(r.getResponse().getContentAsString());
        assertThat(corps.path("statut").asText()).isEqualTo("EN_ATTENTE_ACCEPTATION");
        assertThat(corps.size()).isEqualTo(1);
    }

    @Test
    void statut_d_un_rattachement_d_un_autre_serveur_est_introuvable() throws Exception {
        LicenceServeur proprietaire = serveur(LicenceServeur.LicenceServeurStatut.ACTIF);
        LicenceServeur appelant = serveur(LicenceServeur.LicenceServeurStatut.ACTIF);
        RattachementCompte rattachement = rattachement(proprietaire, RattachementCompte.Etat.ACTIF);

        String autreServeur = mockMvc.perform(get("/api/licence/comptes/" + rattachement.getId())
                        .with(authentication(principal(appelant.getId()))))
                .andExpect(status().isNotFound())
                .andReturn().getResponse().getContentAsString();
        // Meme reponse que pour un identifiant qui n'existe pas : aucune difference observable.
        String inconnu = mockMvc.perform(get("/api/licence/comptes/" + Long.MAX_VALUE)
                        .with(authentication(principal(appelant.getId()))))
                .andExpect(status().isNotFound())
                .andReturn().getResponse().getContentAsString();
        assertThat(autreServeur).isEqualTo(inconnu);
        assertThat(autreServeur).doesNotContain("ACTIF");
    }

    @Test
    void corps_invalide_renvoie_400_generique() throws Exception {
        LicenceServeur serveur = serveur(LicenceServeur.LicenceServeurStatut.ACTIF);
        String trop = "x".repeat(300);
        List<String> corpsInvalides = List.of(
                "pas du json",
                "",
                "[]",
                "{}",
                "{\"nom\":\"A\",\"societeId\":42,\"role\":\"EMPLOYE\"}",
                "{\"email\":\"a@exemple.test\",\"nom\":\"A\",\"societeId\":\"42\",\"role\":\"EMPLOYE\"}",
                "{\"email\":\"a@exemple.test\",\"nom\":\"A\",\"societeId\":4.5,\"role\":\"EMPLOYE\"}",
                "{\"email\":\"a@exemple.test\",\"nom\":\"A\",\"societeId\":0,\"role\":\"EMPLOYE\"}",
                "{\"email\":\"a@exemple.test\",\"nom\":\"A\",\"societeId\":42}",
                "{\"email\":12,\"nom\":\"A\",\"societeId\":42,\"role\":\"EMPLOYE\"}",
                "{\"email\":\"" + trop + "@exemple.test\",\"nom\":\"A\",\"societeId\":42,\"role\":\"EMPLOYE\"}",
                "{\"email\":\"a@exemple.test\",\"nom\":\"" + trop + "\",\"societeId\":42,\"role\":\"EMPLOYE\"}",
                "{\"email\":\"a@exemple.test\",\"nom\":\"A\",\"societeId\":42,\"role\":\"" + "R".repeat(51) + "\"}",
                "{\"email\":\"a@exemple.test\",\"email\":\"b@exemple.test\",\"nom\":\"A\",\"societeId\":42,\"role\":\"EMPLOYE\"}",
                CORPS_VALIDE + " {}",
                "{\"email\":\"a@exemple.test\",\"nom\":\"" + "y".repeat(10_000) + "\",\"societeId\":42,\"role\":\"EMPLOYE\"}",
                "{\"email\":\"a@exemple.test\",\"societeId\":42,\"role\":\"EMPLOYE\",\"nomSociete\":\"" + "S".repeat(201) + "\"}",
                "{\"email\":\"a@exemple.test\",\"societeId\":42,\"role\":\"EMPLOYE\",\"nomSociete\":\"Acme\\u0007\"}",
                "{\"email\":\"a@exemple.test\",\"societeId\":42,\"role\":\"EMPLOYE\",\"nomSociete\":\"Acme\\nCie\"}",
                "{\"email\":\"a@exemple.test\",\"societeId\":42,\"role\":\"EMPLOYE\",\"nomSociete\":12}",
                "{\"email\":\"a@exemple.test\",\"societeId\":42,\"role\":\"EMPLOYE\",\"nomSociete\":\"Acme\\u202eLRAS\"}",
                "{\"email\":\"a@exemple.test\",\"societeId\":42,\"role\":\"EMPLOYE\",\"nomSociete\":\"Ac\\u200bme\"}",
                "{\"email\":\"a@exemple.test\",\"societeId\":42,\"role\":\"EMPLOYE\",\"nomSociete\":\"Acme\\u2028Cie\"}",
                "{\"email\":\"a@exemple.test\",\"societeId\":42,\"role\":\"EMPLOYE\",\"nomSociete\":\"Acme\\u2029Cie\"}");
        for (String corps : corpsInvalides) {
            String reponse = mockMvc.perform(poster(serveur.getId(), corps))
                    .andExpect(status().isBadRequest())
                    .andReturn().getResponse().getContentAsString();
            assertThat(reponse).doesNotContain("exemple.test").doesNotContain("Unrecognized").doesNotContain("Exception");
        }
        verify(service, never()).demanderCreation(any(), any());
    }

    @Test
    void refusee_renvoie_toujours_la_meme_reponse_generique() throws Exception {
        LicenceServeur serveur = serveur(LicenceServeur.LicenceServeurStatut.ACTIF);
        when(service.demanderCreation(any(), any())).thenReturn(ResultatCreation.refusee());

        MvcResult r = mockMvc.perform(poster(serveur.getId(), CORPS_VALIDE)).andExpect(status().isOk()).andReturn();
        JsonNode corps = json.readTree(r.getResponse().getContentAsString());
        assertThat(corps.path("statut").asText()).isEqualTo("REFUSEE");
        assertThat(corps.size()).isEqualTo(1);
    }

    @Test
    void service_indisponible_ou_erreur_inattendue_renvoie_503_sans_detail() throws Exception {
        LicenceServeur serveur = serveur(LicenceServeur.LicenceServeurStatut.ACTIF);

        when(service.demanderCreation(any(), any())).thenThrow(new CreationCompteIndisponibleException());
        String premiere = mockMvc.perform(poster(serveur.getId(), CORPS_VALIDE))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().exists("Retry-After"))
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andReturn().getResponse().getContentAsString();

        org.mockito.Mockito.doThrow(new org.springframework.dao.DataAccessResourceFailureException("secret-detail-sql"))
                .when(service).demanderCreation(any(), any());
        String seconde = mockMvc.perform(poster(serveur.getId(), CORPS_VALIDE))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().exists("Retry-After"))
                .andReturn().getResponse().getContentAsString();

        assertThat(seconde).isEqualTo(premiere).doesNotContain("secret").doesNotContain("Exception");
    }

    @Test
    void limite_d_adresses_du_serveur_renvoie_429_avec_retry_after_et_corps_generique() throws Exception {
        LicenceServeur serveur = serveur(LicenceServeur.LicenceServeurStatut.ACTIF);
        org.mockito.Mockito.doThrow(new CreationCompteLimiteAtteinteException())
                .when(service).demanderCreation(any(), any());

        String corps = mockMvc.perform(poster(serveur.getId(), CORPS_VALIDE))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andReturn().getResponse().getContentAsString();
        assertThat(corps).doesNotContain("exemple.test").doesNotContain("alice").doesNotContain("Exception");
        assertThat(json.readTree(corps).size()).isEqualTo(1);
    }

    @Test
    void erreur_base_en_verifiant_l_appelant_renvoie_503_pas_403() throws Exception {
        LicenceServeur serveur = serveur(LicenceServeur.LicenceServeurStatut.ACTIF);
        org.mockito.Mockito.doThrow(new org.springframework.dao.DataAccessResourceFailureException("secret-detail-sql"))
                .when(serveursEspion).findById(serveur.getId());

        String post = mockMvc.perform(poster(serveur.getId(), CORPS_VALIDE))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().exists("Retry-After"))
                .andReturn().getResponse().getContentAsString();
        mockMvc.perform(get("/api/licence/comptes/1").with(authentication(principal(serveur.getId()))))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().exists("Retry-After"));
        assertThat(post).doesNotContain("secret");
        verify(service, never()).demanderCreation(any(), any());
    }

    @Test
    void type_de_contenu_non_json_renvoie_415_generique() throws Exception {
        LicenceServeur serveur = serveur(LicenceServeur.LicenceServeurStatut.ACTIF);
        for (MediaType type : List.of(MediaType.TEXT_PLAIN, MediaType.APPLICATION_FORM_URLENCODED)) {
            String corps = mockMvc.perform(post("/api/licence/comptes").with(authentication(principal(serveur.getId())))
                            .contentType(type).content(CORPS_VALIDE))
                    .andExpect(status().isUnsupportedMediaType())
                    .andExpect(header().string("Cache-Control", containsString("no-store")))
                    .andReturn().getResponse().getContentAsString();
            assertThat(corps).doesNotContain("exemple.test").doesNotContain("Exception");
        }
        verify(service, never()).demanderCreation(any(), any());
    }

    @Test
    void identifiant_non_numerique_ou_trop_grand_renvoie_le_meme_404_generique() throws Exception {
        LicenceServeur serveur = serveur(LicenceServeur.LicenceServeurStatut.ACTIF);
        String inconnu = mockMvc.perform(get("/api/licence/comptes/" + Long.MAX_VALUE)
                        .with(authentication(principal(serveur.getId()))))
                .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        for (String id : List.of("abc", "99999999999999999999999", "-1", "1.5")) {
            mockMvc.perform(get("/api/licence/comptes/" + id).with(authentication(principal(serveur.getId()))))
                    .andExpect(status().isNotFound())
                    .andExpect(header().string("Cache-Control", containsString("no-store")))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().string(inconnu));
        }
    }

    @Test
    void le_controleur_pose_lui_meme_no_store_sur_ses_refus() throws Exception {
        // Appel direct, hors chaine de securite : seul le controleur peut poser l'en-tete.
        org.springframework.security.core.context.SecurityContextHolder.clearContext();
        ComptesApiController direct = new ComptesApiController(service,
                org.mockito.Mockito.mock(LicenceServeurRepository.class),
                org.mockito.Mockito.mock(RattachementCompteRepository.class));
        var refus = direct.creer(new org.springframework.mock.web.MockHttpServletRequest());
        assertThat(refus.getStatusCode().value()).isEqualTo(403);
        assertThat(refus.getHeaders().getCacheControl()).contains("no-store");
        var refusGet = direct.statut("1");
        assertThat(refusGet.getStatusCode().value()).isEqualTo(403);
        assertThat(refusGet.getHeaders().getCacheControl()).contains("no-store");
    }

    // ── utilitaires ──────────────────────────────────────────────────────────

    private static UsernamePasswordAuthenticationToken principal(Long id) {
        return UsernamePasswordAuthenticationToken.authenticated(
                id, null, List.of(new SimpleGrantedAuthority(LicenceApiKeyAuthFilter.AUTHORITY)));
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder poster(Long serveurId, String corps) {
        return post("/api/licence/comptes").with(authentication(principal(serveurId)))
                .contentType(MediaType.APPLICATION_JSON).content(corps);
    }

    private LicenceServeur serveur(LicenceServeur.LicenceServeurStatut statut) {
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
        s.setStatut(statut);
        return licenceServeurRepository.save(s);
    }

    private RattachementCompte rattachement(LicenceServeur serveur, RattachementCompte.Etat etat) {
        IdentiteCompte i = new IdentiteCompte();
        i.setEmail(UUID.randomUUID() + "@exemple.test");
        i = identiteCompteRepository.save(i);
        RattachementCompte r = new RattachementCompte();
        r.setIdentiteId(i.getId());
        r.setLicenceServeurId(serveur.getId());
        r.setSocieteIdServeur(42L);
        r.setRole("EMPLOYE");
        r.setEtat(etat);
        return rattachementCompteRepository.saveAndFlush(r);
    }
}
