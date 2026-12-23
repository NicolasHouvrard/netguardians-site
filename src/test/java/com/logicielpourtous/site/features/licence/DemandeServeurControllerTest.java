package com.logicielpourtous.site.features.licence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.commun.ServerRole;

/** {@code POST /api/licence/demandes-serveur} : signal d'un partenaire principal vers le Maitre. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class DemandeServeurControllerTest {

    private static final String CHEMIN = "/api/licence/demandes-serveur";
    /** SIREN a cle de Luhn valide. */
    private static final String SIREN = "732829320";

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private CompteLicenceRepository comptes;
    @Autowired private LicenceServeurRepository serveurs;
    @Autowired private DemandeServeurRepository demandes;

    private static String corps(String siren, String raison, String email, String motif) {
        return "{\"siren\":\"" + siren + "\",\"raisonSociale\":\"" + raison + "\",\"email\":\"" + email
                + "\",\"motif\":\"" + motif + "\"}";
    }

    private static final String VALIDE = corps(SIREN, "Acme SARL", "contact@exemple.test", "Un serveur pour notre agence");

    @Test
    void sansCleOnRecoit401() throws Exception {
        mockMvc.perform(post(CHEMIN).contentType(MediaType.APPLICATION_JSON).content(VALIDE))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post(CHEMIN).header(LicenceApiKeyAuthFilter.HEADER, "cle-invalide-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON).content(VALIDE))
                .andExpect(status().isUnauthorized());
        assertThat(demandes.count()).isZero();
    }

    @Test
    void uneDemandeEstEnregistreeAvecLeServeurDeLaCle() throws Exception {
        LicenceServeur serveur = serveur(ServerRole.PARTNER, LicenceServeur.LicenceServeurStatut.ACTIF);

        mockMvc.perform(poster(serveur.getId(), VALIDE))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")));

        List<DemandeServeur> toutes = demandes.findAll();
        assertThat(toutes).hasSize(1);
        DemandeServeur d = toutes.get(0);
        assertThat(d.getLicenceServeurId()).isEqualTo(serveur.getId());
        assertThat(d.getSiren()).isEqualTo(SIREN);
        assertThat(d.getRaisonSociale()).isEqualTo("Acme SARL");
        assertThat(d.getEmail()).isEqualTo("contact@exemple.test");
        assertThat(d.getMotif()).isEqualTo("Un serveur pour notre agence");
        assertThat(d.getStatut()).isEqualTo(DemandeServeur.RECUE);
        assertThat(d.getTraiteePar()).isNull();
    }

    @Test
    void unSirenAvecEspacesEstNormalise() throws Exception {
        LicenceServeur serveur = serveur(ServerRole.PARTNER, LicenceServeur.LicenceServeurStatut.ACTIF);
        mockMvc.perform(poster(serveur.getId(), corps("732 829 320", "Acme", "a@exemple.test", "m")))
                .andExpect(status().isOk());
        assertThat(demandes.findAll().get(0).getSiren()).isEqualTo(SIREN);
    }

    @Test
    void unServeurRevoqueOuInconnuEstRefuse() throws Exception {
        LicenceServeur revoque = serveur(ServerRole.PARTNER, LicenceServeur.LicenceServeurStatut.REVOQUE);
        mockMvc.perform(poster(revoque.getId(), VALIDE)).andExpect(status().isForbidden());
        mockMvc.perform(poster(Long.MAX_VALUE, VALIDE)).andExpect(status().isForbidden());
        assertThat(demandes.count()).isZero();
    }

    @Test
    void unServeurQuiNEstPasPartenaireEstRefuse() throws Exception {
        LicenceServeur client = serveur(ServerRole.CLIENT, LicenceServeur.LicenceServeurStatut.ACTIF);
        mockMvc.perform(poster(client.getId(), VALIDE)).andExpect(status().isForbidden());
        assertThat(demandes.count()).isZero();
    }

    @Test
    void leCorpsNePeutPasChangerLeServeurAppelant() throws Exception {
        LicenceServeur serveur = serveur(ServerRole.PARTNER, LicenceServeur.LicenceServeurStatut.ACTIF);
        LicenceServeur autre = serveur(ServerRole.PARTNER, LicenceServeur.LicenceServeurStatut.ACTIF);
        for (String champ : List.of("licenceServeurId", "serveurId", "cleApi")) {
            String piege = VALIDE.substring(0, VALIDE.length() - 1) + ",\"" + champ + "\":" + autre.getId() + "}";
            mockMvc.perform(poster(serveur.getId(), piege)).andExpect(status().isBadRequest());
        }
        assertThat(demandes.count()).isZero();

        mockMvc.perform(poster(serveur.getId(), VALIDE)).andExpect(status().isOk());
        assertThat(demandes.findAll()).extracting(DemandeServeur::getLicenceServeurId).containsExactly(serveur.getId());
    }

    @Test
    void lasixiemeDemandeOuverteEstRefusee() throws Exception {
        LicenceServeur serveur = serveur(ServerRole.PARTNER, LicenceServeur.LicenceServeurStatut.ACTIF);
        for (int i = 0; i < DemandeServeurService.MAX_OUVERTES; i++) {
            mockMvc.perform(poster(serveur.getId(), VALIDE)).andExpect(status().isOk());
        }
        mockMvc.perform(poster(serveur.getId(), VALIDE))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Cache-Control", containsString("no-store")));
        assertThat(demandes.count()).isEqualTo(DemandeServeurService.MAX_OUVERTES);
    }

    @Test
    void laLimiteEstParServeurEtNeCompteQueLesDemandesRecues() throws Exception {
        LicenceServeur a = serveur(ServerRole.PARTNER, LicenceServeur.LicenceServeurStatut.ACTIF);
        LicenceServeur b = serveur(ServerRole.PARTNER, LicenceServeur.LicenceServeurStatut.ACTIF);
        for (int i = 0; i < DemandeServeurService.MAX_OUVERTES; i++) {
            mockMvc.perform(poster(a.getId(), VALIDE)).andExpect(status().isOk());
        }
        // Le serveur B n'est pas affecte par le plafond atteint par A.
        mockMvc.perform(poster(b.getId(), VALIDE)).andExpect(status().isOk());
        // Une demande traitee ne compte plus : A peut en redeposer une.
        DemandeServeur premiere = demandes.findAll().stream()
                .filter(d -> d.getLicenceServeurId().equals(a.getId())).findFirst().orElseThrow();
        premiere.setStatut(DemandeServeur.TRAITEE);
        demandes.saveAndFlush(premiere);
        mockMvc.perform(poster(a.getId(), VALIDE)).andExpect(status().isOk());
        mockMvc.perform(poster(a.getId(), VALIDE)).andExpect(status().isTooManyRequests());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM demandes_serveur WHERE licence_serveur_id = ?",
                Long.class, b.getId())).isEqualTo(1L);
    }

    @Test
    void desChampsInvalidesSontRefuses() throws Exception {
        LicenceServeur serveur = serveur(ServerRole.PARTNER, LicenceServeur.LicenceServeurStatut.ACTIF);
        List<String> invalides = List.of(
                corps("732829321", "Acme", "a@exemple.test", "m"),   // Luhn faux
                corps("12345", "Acme", "a@exemple.test", "m"),
                corps("abcdefghi", "Acme", "a@exemple.test", "m"),
                corps("", "Acme", "a@exemple.test", "m"),
                corps(SIREN, "", "a@exemple.test", "m"),
                corps(SIREN, "   ", "a@exemple.test", "m"),
                corps(SIREN, "R".repeat(256), "a@exemple.test", "m"),
                corps(SIREN, "Acme\\nCie", "a@exemple.test", "m"),
                corps(SIREN, "Acme", "pas-un-email", "m"),
                corps(SIREN, "Acme", "a".repeat(250) + "@exemple.test", "m"),
                corps(SIREN, "Acme", "a@exemple.test", ""),
                corps(SIREN, "Acme", "a@exemple.test", "M".repeat(1001)),
                corps(SIREN, "Acme", "a@exemple.test", "x\\u0007y"),
                "{\"siren\":\"" + SIREN + "\",\"raisonSociale\":\"Acme\",\"email\":\"a@exemple.test\"}",
                "{\"siren\":" + SIREN + ",\"raisonSociale\":\"Acme\",\"email\":\"a@exemple.test\",\"motif\":\"m\"}",
                "pas du json", "", "[]", VALIDE + " {}");
        for (String c : invalides) {
            String reponse = mockMvc.perform(poster(serveur.getId(), c))
                    .andExpect(status().isBadRequest())
                    .andReturn().getResponse().getContentAsString();
            assertThat(reponse).doesNotContain("exemple.test").doesNotContain("Exception");
        }
        assertThat(demandes.count()).isZero();
    }

    @Test
    void lesLongueursMaximalesSontAcceptees() throws Exception {
        LicenceServeur serveur = serveur(ServerRole.PARTNER, LicenceServeur.LicenceServeurStatut.ACTIF);
        String email = "a".repeat(64) + "@" + "d".repeat(60) + ".test";
        mockMvc.perform(poster(serveur.getId(), corps(SIREN, "R".repeat(255), email, "M".repeat(1000))))
                .andExpect(status().isOk());
        DemandeServeur d = demandes.findAll().get(0);
        assertThat(d.getRaisonSociale()).hasSize(255);
        assertThat(d.getMotif()).hasSize(1000);
    }

    @Test
    void unTypeDeContenuNonJsonEstRefuse() throws Exception {
        LicenceServeur serveur = serveur(ServerRole.PARTNER, LicenceServeur.LicenceServeurStatut.ACTIF);
        mockMvc.perform(post(CHEMIN).with(authentication(principal(serveur.getId())))
                        .contentType(MediaType.TEXT_PLAIN).content(VALIDE))
                .andExpect(status().isUnsupportedMediaType());
        assertThat(demandes.count()).isZero();
    }

    @Test
    void lesAutresMethodesNeSontPasOuvertes() throws Exception {
        LicenceServeur serveur = serveur(ServerRole.PARTNER, LicenceServeur.LicenceServeurStatut.ACTIF);
        mockMvc.perform(get(CHEMIN).with(authentication(principal(serveur.getId()))))
                .andExpect(status().isForbidden());
    }

    // ── utilitaires ──────────────────────────────────────────────────────────

    private static UsernamePasswordAuthenticationToken principal(Long id) {
        return UsernamePasswordAuthenticationToken.authenticated(
                id, null, List.of(new SimpleGrantedAuthority(LicenceApiKeyAuthFilter.AUTHORITY)));
    }

    private static MockHttpServletRequestBuilder poster(Long serveurId, String corps) {
        return post(CHEMIN).with(authentication(principal(serveurId)))
                .contentType(MediaType.APPLICATION_JSON).content(corps);
    }

    private LicenceServeur serveur(ServerRole role, LicenceServeur.LicenceServeurStatut statut) {
        CompteLicence c = new CompteLicence();
        c.setLogin("compte-licence-" + UUID.randomUUID());
        c.setMotDePasseHash("x");
        c.setTypeAbonnement(CompteLicence.TypeAbonnement.ILLIMITE);
        c.setFrequence(CompteLicence.Frequence.MENSUEL);
        c.setNombreServeursAutorises(5);
        c.setActif(true);
        c = comptes.save(c);
        LicenceServeur s = new LicenceServeur();
        s.setCompteId(c.getId());
        s.setRole(role);
        s.setIdentifiantInstallationStable(UUID.randomUUID().toString());
        s.setStatut(statut);
        return serveurs.save(s);
    }
}
