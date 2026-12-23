package com.logicielpourtous.site.features.licence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.logicielpourtous.site.features.commun.ServerRole;

/** {@code GET /api/licence/partenaire-principal} : le SIREN du partenaire principal du serveur appelant. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class PartenairePrincipalControllerTest {

    private static final String ROUTE = "/api/licence/partenaire-principal";

    @Autowired private MockMvc mockMvc;
    @Autowired private CompteLicenceRepository compteLicenceRepository;
    @Autowired private LicenceServeurRepository licenceServeurRepository;
    @Autowired private org.springframework.jdbc.core.JdbcTemplate jdbc;
    @Autowired private jakarta.persistence.EntityManager entityManager;

    private final ObjectMapper json = new ObjectMapper();

    @Test
    void renvoieLeSirenDuServeurAppelant() throws Exception {
        LicenceServeur s = serveur(LicenceServeur.LicenceServeurStatut.ACTIF, "732829320");
        JsonNode corps = appeler(s.getId());
        assertThat(corps.path("siren").asText()).isEqualTo("732829320");
    }

    @Test
    void laRouteRenvoieSirenRaisonSocialeEtEmailDuServeurAppelant() throws Exception {
        LicenceServeur s = serveur(LicenceServeur.LicenceServeurStatut.ACTIF, "732829320");
        jdbc.update("update licence_serveurs set partenaire_principal_raison_sociale = ?, partenaire_principal_email = ? where id = ?",
                "Société Exemple", "contact@exemple.fr", s.getId());
        entityManager.flush();
        entityManager.clear();

        JsonNode corps = appeler(s.getId());

        assertThat(corps.path("siren").asText()).isEqualTo("732829320");
        assertThat(corps.path("raisonSociale").asText()).isEqualTo("Société Exemple");
        assertThat(corps.path("email").asText()).isEqualTo("contact@exemple.fr");
    }

    @Test
    void lesValeursAbsentesSontRenvoyeesNull() throws Exception {
        LicenceServeur s = serveur(LicenceServeur.LicenceServeurStatut.ACTIF, null);
        JsonNode corps = appeler(s.getId());
        assertThat(corps.has("raisonSociale")).isTrue();
        assertThat(corps.get("raisonSociale").isNull()).isTrue();
        assertThat(corps.has("email")).isTrue();
        assertThat(corps.get("email").isNull()).isTrue();
    }

    @Test
    void unServeurNeVoitQueSesPropresValeurs() throws Exception {
        LicenceServeur a = serveur(LicenceServeur.LicenceServeurStatut.ACTIF, "732829320");
        LicenceServeur b = serveur(LicenceServeur.LicenceServeurStatut.ACTIF, "552100554");
        jdbc.update("update licence_serveurs set partenaire_principal_raison_sociale = ?, partenaire_principal_email = ? where id = ?",
                "Alpha", "alpha@exemple.fr", a.getId());
        jdbc.update("update licence_serveurs set partenaire_principal_raison_sociale = ?, partenaire_principal_email = ? where id = ?",
                "Beta", "beta@exemple.fr", b.getId());
        entityManager.flush();
        entityManager.clear();

        JsonNode ca = appeler(a.getId());
        JsonNode cb = appeler(b.getId());

        assertThat(ca.path("raisonSociale").asText()).isEqualTo("Alpha");
        assertThat(ca.path("email").asText()).isEqualTo("alpha@exemple.fr");
        assertThat(cb.path("raisonSociale").asText()).isEqualTo("Beta");
        assertThat(cb.path("email").asText()).isEqualTo("beta@exemple.fr");
    }

    @Test
    void renvoieNullQuandRienNEstDesigne() throws Exception {
        LicenceServeur s = serveur(LicenceServeur.LicenceServeurStatut.ACTIF, null);
        JsonNode corps = appeler(s.getId());
        assertThat(corps.has("siren")).isTrue();
        assertThat(corps.get("siren").isNull()).isTrue();
    }

    @Test
    void enregistreLaDateDeLecture() throws Exception {
        LicenceServeur s = serveur(LicenceServeur.LicenceServeurStatut.ACTIF, "732829320");
        assertThat(dateEnBase(s.getId())).isNull();
        appeler(s.getId());
        assertThat(dateEnBase(s.getId())).isNotNull();
    }

    @Test
    void laDateDeLectureNeReecritQueSaColonne() throws Exception {
        LicenceServeur s = serveur(LicenceServeur.LicenceServeurStatut.ACTIF, "732829320");
        entityManager.flush();
        // L'entite est deja chargee (ancienne valeur) quand le Maitre designe un autre SIREN en base.
        jdbc.update("update licence_serveurs set partenaire_principal_siren = ? where id = ?", "552100554", s.getId());

        JsonNode corps = appeler(s.getId());

        entityManager.flush();
        assertThat(sirenEnBase(s.getId())).isEqualTo("552100554");
        assertThat(corps.path("siren").asText()).isEqualTo("552100554");
        assertThat(dateEnBase(s.getId())).isNotNull();
    }

    @Test
    void principalNonLong403SansToucherLaDate() throws Exception {
        LicenceServeur s = serveur(LicenceServeur.LicenceServeurStatut.ACTIF, "732829320");
        var autre = UsernamePasswordAuthenticationToken.authenticated(
                "pas-un-long", null, List.of(new SimpleGrantedAuthority(LicenceApiKeyAuthFilter.AUTHORITY)));
        mockMvc.perform(get(ROUTE).with(authentication(autre))).andExpect(status().isForbidden());
        assertThat(dateEnBase(s.getId())).isNull();
    }

    @Test
    void autresMethodesRefuseesSansToucherLaDate() throws Exception {
        LicenceServeur s = serveur(LicenceServeur.LicenceServeurStatut.ACTIF, "732829320");
        int post = mockMvc.perform(post(ROUTE).with(authentication(principal(s.getId()))))
                .andReturn().getResponse().getStatus();
        int put = mockMvc.perform(put(ROUTE).with(authentication(principal(s.getId()))))
                .andReturn().getResponse().getStatus();
        assertThat(post).isNotEqualTo(200).isGreaterThanOrEqualTo(400);
        assertThat(put).isNotEqualTo(200).isGreaterThanOrEqualTo(400);
        assertThat(dateEnBase(s.getId())).isNull();
    }

    @Test
    void appelRefuseNeModifiePasLaDate() throws Exception {
        LicenceServeur s = serveur(LicenceServeur.LicenceServeurStatut.REVOQUE, "732829320");
        mockMvc.perform(get(ROUTE).with(authentication(principal(s.getId())))).andExpect(status().isForbidden());
        assertThat(dateEnBase(s.getId())).isNull();
    }

    @Test
    void unServeurNeVoitPasLeSirenDUnAutre() throws Exception {
        LicenceServeur a = serveur(LicenceServeur.LicenceServeurStatut.ACTIF, "732829320");
        LicenceServeur b = serveur(LicenceServeur.LicenceServeurStatut.ACTIF, "552100554");
        assertThat(appeler(a.getId()).path("siren").asText()).isEqualTo("732829320");
        assertThat(appeler(b.getId()).path("siren").asText()).isEqualTo("552100554");
    }

    @Test
    void serveurRevoque403() throws Exception {
        LicenceServeur s = serveur(LicenceServeur.LicenceServeurStatut.REVOQUE, "732829320");
        mockMvc.perform(get(ROUTE).with(authentication(principal(s.getId()))))
                .andExpect(status().isForbidden());
    }

    @Test
    void serveurInconnu403() throws Exception {
        mockMvc.perform(get(ROUTE).with(authentication(principal(Long.MAX_VALUE))))
                .andExpect(status().isForbidden());
    }

    @Test
    void sansAuthentification401() throws Exception {
        mockMvc.perform(get(ROUTE)).andExpect(status().isUnauthorized());
    }

    @Test
    void reponseSansCache() throws Exception {
        LicenceServeur s = serveur(LicenceServeur.LicenceServeurStatut.ACTIF, null);
        mockMvc.perform(get(ROUTE).with(authentication(principal(s.getId()))))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", Matchers.containsString("no-store")));
    }

    // ── utilitaires ──────────────────────────────────────────────────────────

    private Object dateEnBase(Long id) {
        entityManager.flush();
        return jdbc.queryForList("select partenaire_principal_lu_a from licence_serveurs where id = ?", id)
                .get(0).get("partenaire_principal_lu_a");
    }

    private String sirenEnBase(Long id) {
        return jdbc.queryForObject("select partenaire_principal_siren from licence_serveurs where id = ?",
                String.class, id);
    }

    private static UsernamePasswordAuthenticationToken principal(Long id) {
        return UsernamePasswordAuthenticationToken.authenticated(
                id, null, List.of(new SimpleGrantedAuthority(LicenceApiKeyAuthFilter.AUTHORITY)));
    }

    private JsonNode appeler(Long serveurId) throws Exception {
        MvcResult r = mockMvc.perform(get(ROUTE).with(authentication(principal(serveurId))))
                .andExpect(status().isOk())
                .andReturn();
        return json.readTree(r.getResponse().getContentAsString());
    }

    private LicenceServeur serveur(LicenceServeur.LicenceServeurStatut statut, String siren) {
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
        s.setPartenairePrincipalSiren(siren);
        return licenceServeurRepository.save(s);
    }
}
