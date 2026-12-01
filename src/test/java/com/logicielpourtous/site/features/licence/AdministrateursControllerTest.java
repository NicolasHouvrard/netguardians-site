package com.logicielpourtous.site.features.licence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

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

/** {@code GET /api/licence/administrateurs} : liste des administrateurs federes du compte de l'appelant. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AdministrateursControllerTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private CompteLicenceRepository compteLicenceRepository;
    @Autowired private LicenceServeurRepository licenceServeurRepository;
    @Autowired private AdministrateurFedereRepository administrateurFedereRepository;

    private final ObjectMapper json = new ObjectMapper();

    @Test
    void renvoie_les_administrateurs_du_compte_de_l_appelant_seulement() throws Exception {
        CompteLicence compteA = compte();
        CompteLicence compteB = compte();
        LicenceServeur serveurA = serveur(compteA, ServerRole.CLIENT, LicenceServeur.LicenceServeurStatut.ACTIF, true);
        LicenceServeur serveurB = serveur(compteB, ServerRole.PARTNER, LicenceServeur.LicenceServeurStatut.ACTIF, true);
        admin(compteA, "a1@exemple.test");
        admin(compteA, "a2@exemple.test");
        admin(compteB, "b1@exemple.test");

        assertThat(emails(appeler(serveurA.getId()))).containsExactlyInAnyOrder("a1@exemple.test", "a2@exemple.test");
        assertThat(emails(appeler(serveurB.getId()))).containsExactly("b1@exemple.test");
        assertThat(administrateurFedereRepository.findEmailsByCompteId(compteA.getId()))
                .containsExactlyInAnyOrder("a1@exemple.test", "a2@exemple.test");
        assertThat(administrateurFedereRepository.existsByCompteIdAndEmail(compteA.getId(), "a1@exemple.test")).isTrue();
        assertThat(administrateurFedereRepository.existsByCompteIdAndEmail(compteA.getId(), "b1@exemple.test")).isFalse();
    }

    @Test
    void renvoie_une_liste_vide_si_la_case_du_serveur_est_decochee() throws Exception {
        CompteLicence compte = compte();
        LicenceServeur coche = serveur(compte, ServerRole.CLIENT, LicenceServeur.LicenceServeurStatut.ACTIF, true);
        LicenceServeur decoche = serveur(compte, ServerRole.CLIENT, LicenceServeur.LicenceServeurStatut.ACTIF, false);
        admin(compte, "x@exemple.test");

        assertThat(emails(appeler(coche.getId()))).containsExactly("x@exemple.test");
        assertThat(emails(appeler(decoche.getId()))).isEmpty();
    }

    @Test
    void un_administrateur_sans_portee_est_renvoye_a_tous_les_serveurs_du_compte() throws Exception {
        CompteLicence compte = compte();
        LicenceServeur s1 = serveur(compte, ServerRole.CLIENT, LicenceServeur.LicenceServeurStatut.ACTIF, true);
        LicenceServeur s2 = serveur(compte, ServerRole.PARTNER, LicenceServeur.LicenceServeurStatut.ACTIF, true);
        admin(compte, "tous@exemple.test");

        assertThat(emails(appeler(s1.getId()))).containsExactly("tous@exemple.test");
        assertThat(emails(appeler(s2.getId()))).containsExactly("tous@exemple.test");
    }

    @Test
    void un_administrateur_limite_n_est_renvoye_qu_aux_serveurs_choisis() throws Exception {
        CompteLicence compte = compte();
        LicenceServeur choisi = serveur(compte, ServerRole.CLIENT, LicenceServeur.LicenceServeurStatut.ACTIF, true);
        LicenceServeur autre = serveur(compte, ServerRole.PARTNER, LicenceServeur.LicenceServeurStatut.ACTIF, true);
        AdministrateurFedere limite = admin(compte, "limite@exemple.test");
        admin(compte, "libre@exemple.test");
        limite.getServeurIds().add(choisi.getId());
        administrateurFedereRepository.saveAndFlush(limite);

        assertThat(emails(appeler(choisi.getId()))).containsExactlyInAnyOrder("limite@exemple.test", "libre@exemple.test");
        assertThat(emails(appeler(autre.getId()))).containsExactly("libre@exemple.test");
    }

    @Test
    void renvoie_403_si_le_principal_n_est_pas_un_serveur_actif() throws Exception {
        CompteLicence compte = compte();
        LicenceServeur revoque = serveur(compte, ServerRole.CLIENT, LicenceServeur.LicenceServeurStatut.REVOQUE, true);
        admin(compte, "x@exemple.test");

        mockMvc.perform(get("/api/licence/administrateurs").with(authentication(principal(revoque.getId()))))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/licence/administrateurs").with(authentication(principal(Long.MAX_VALUE))))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/licence/administrateurs"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void la_version_change_quand_la_liste_change() throws Exception {
        CompteLicence compte = compte();
        LicenceServeur serveur = serveur(compte, ServerRole.CLIENT, LicenceServeur.LicenceServeurStatut.ACTIF, true);
        admin(compte, "b@exemple.test");

        long v1 = version(appeler(serveur.getId()));
        assertThat(version(appeler(serveur.getId()))).isEqualTo(v1);
        admin(compte, "a@exemple.test");
        long v2 = version(appeler(serveur.getId()));
        assertThat(v2).isNotEqualTo(v1).isNotNegative();
    }

    @Test
    void une_entree_invalide_est_ecartee_sans_bloquer_les_autres() throws Exception {
        CompteLicence compte = compte();
        LicenceServeur serveur = serveur(compte, ServerRole.CLIENT, LicenceServeur.LicenceServeurStatut.ACTIF, true);
        admin(compte, "valide@exemple.test");
        admin(compte, "pas une adresse");
        admin(compte, "  Majuscules@Exemple.TEST ");

        assertThat(emails(appeler(serveur.getId())))
                .containsExactly("majuscules@exemple.test", "valide@exemple.test");
    }

    // ── utilitaires ──────────────────────────────────────────────────────────

    private static UsernamePasswordAuthenticationToken principal(Long id) {
        return UsernamePasswordAuthenticationToken.authenticated(
                id, null, List.of(new SimpleGrantedAuthority(LicenceApiKeyAuthFilter.AUTHORITY)));
    }

    private JsonNode appeler(Long serveurId) throws Exception {
        MvcResult r = mockMvc.perform(get("/api/licence/administrateurs").with(authentication(principal(serveurId))))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andReturn();
        return json.readTree(r.getResponse().getContentAsString());
    }

    private static List<String> emails(JsonNode corps) {
        List<String> liste = new ArrayList<>();
        corps.path("administrateurs").forEach(n -> liste.add(n.asText()));
        return liste;
    }

    private static long version(JsonNode corps) {
        return corps.path("version").asLong();
    }

    private CompteLicence compte() {
        CompteLicence c = new CompteLicence();
        c.setLogin("compte-licence-" + UUID.randomUUID());
        c.setMotDePasseHash("x");
        c.setTypeAbonnement(CompteLicence.TypeAbonnement.ILLIMITE);
        c.setFrequence(CompteLicence.Frequence.MENSUEL);
        c.setNombreServeursAutorises(5);
        c.setActif(true);
        return compteLicenceRepository.save(c);
    }

    private LicenceServeur serveur(CompteLicence compte, ServerRole role,
                                   LicenceServeur.LicenceServeurStatut statut, boolean administrateursFederes) {
        LicenceServeur s = new LicenceServeur();
        s.setCompteId(compte.getId());
        s.setRole(role);
        s.setIdentifiantInstallationStable(UUID.randomUUID().toString());
        s.setStatut(statut);
        s.setAdministrateursFederes(administrateursFederes);
        return licenceServeurRepository.save(s);
    }

    private AdministrateurFedere admin(CompteLicence compte, String email) {
        AdministrateurFedere a = new AdministrateurFedere();
        a.setCompteLicenceId(compte.getId());
        a.setEmail(email);
        a.setAjoutePar("test");
        return administrateurFedereRepository.save(a);
    }
}
