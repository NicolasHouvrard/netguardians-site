package com.logicielpourtous.site.features.licence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.logicielpourtous.site.features.clients.CreationPartenairePrincipalService;
import com.logicielpourtous.site.features.commun.ServerRole;
import com.logicielpourtous.site.features.commun.ServerRoleProperties;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * Bout en bout, sans transaction de test : approbation, enrolement de la machine avec les identifiants renvoyes,
 * echange de la cle, lecture du partenaire principal, puis creation de la societe principale par le serveur ; et
 * aucun secret (mot de passe, code d'enrolement, cle API) dans les journaux. Les ecritures reelles sont nettoyees ensuite.
 */
@SpringBootTest
@AutoConfigureMockMvc
class DemandeServeurApprobationBoutEnBoutTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private DemandeServeurService service;
    @Autowired private DemandeServeurRepository demandes;
    @Autowired private LicenceServeurRepository serveurs;
    @Autowired private CompteLicenceRepository comptes;
    @Autowired private JetonClientRepository jetons;
    @Autowired private CreationPartenairePrincipalService creation;
    @Autowired private ServerRoleProperties role;
    @Autowired private JdbcTemplate jdbc;

    private final ObjectMapper json = new ObjectMapper();
    private final List<Long> demandesCreees = new ArrayList<>();
    private final List<Long> serveursCrees = new ArrayList<>();
    private final List<Long> comptesCrees = new ArrayList<>();
    private String siren;
    private String email;

    @AfterEach
    void nettoyer() {
        role.setRole("MASTER");
        if (siren != null) {
            for (LicenceServeur s : serveurs.findAll()) {
                if (siren.equals(s.getPartenairePrincipalSiren())) {
                    serveursCrees.add(s.getId());
                    comptesCrees.add(s.getCompteId());
                }
            }
        }
        jdbc.update("DELETE FROM appartenances_roles WHERE appartenance_id IN "
                + "(SELECT a.id FROM appartenances a JOIN users u ON u.id = a.user_id WHERE u.email = ?)", email);
        jdbc.update("DELETE FROM appartenances WHERE user_id IN (SELECT id FROM users WHERE email = ?)", email);
        jdbc.update("DELETE FROM users_roles WHERE user_id IN (SELECT id FROM users WHERE email = ?)", email);
        jdbc.update("DELETE FROM users WHERE email = ?", email);
        for (Long id : jdbc.queryForList("SELECT id FROM societes_identites WHERE siren = ?", Long.class, siren)) {
            Long tenant = jdbc.queryForObject("SELECT proprietaire_tenant_id FROM societes_identites WHERE id = ?",
                    Long.class, id);
            jdbc.update("DELETE FROM reglages_manager WHERE client_societe_id = ?", id);
            jdbc.update("DELETE FROM plafonds_client WHERE client_societe_id = ?", id);
            jdbc.update("DELETE FROM partenaires_etat WHERE societe_id = ?", id);
            jdbc.update("DELETE FROM societe_capacites WHERE societe_id = ?", id);
            jdbc.update("DELETE FROM appartenances WHERE societe_id = ?", id);
            jdbc.update("DELETE FROM societes_identites WHERE id = ?", id);
            if (tenant != null) {
                String schema = jdbc.queryForObject("SELECT schema_name FROM tenants WHERE id = ?", String.class, tenant);
                jdbc.update("DELETE FROM tenants WHERE id = ?", tenant);
                jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
            }
        }
        demandes.deleteAllById(demandesCreees);
        for (Long compteCree : comptesCrees) {
            serveurs.deleteAll(serveurs.findByCompteId(compteCree));
            jetons.deleteAll(jetons.findAll().stream().filter(j -> compteCree.equals(j.getCompteId())).toList());
        }
        serveurs.deleteAllById(serveursCrees);
        comptes.deleteAllById(comptesCrees);
    }

    @Test
    void approbationPuisEnrolementPuisLecturePuisCreationDuPrincipal_sansSecretDansLesJournaux() throws Exception {
        siren = com.logicielpourtous.site.features.licence.DemandeServeurApprobationTest.sirenValide();
        email = "principal-" + UUID.randomUUID() + "@example.test";
        DemandeServeur d = demande();

        Logger racine = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> journal = new ListAppender<>();
        journal.start();
        racine.addAppender(journal);
        String motDePasse;
        String code;
        String cleApi;
        try {
            DemandeServeurService.Approbation a = service.approuver(d.getId(), "admin-serveur@exemple.test");
            motDePasse = a.motDePasse();

            String enregistrer = "{\"login\":\"" + a.login() + "\",\"motDePasse\":\"" + motDePasse
                    + "\",\"roleVoulu\":\"PARTNER\",\"identifiantInstallationStable\":\"" + UUID.randomUUID()
                    + "\",\"adresseDeclaree\":\"192.168.1.10\"}";
            String reponse = mockMvc.perform(post("/api/licence/enregistrer").contentType(MediaType.APPLICATION_JSON)
                            .content(enregistrer))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            code = json.readTree(reponse).path("codeEnrolement").asText();
            assertThat(code).isNotBlank();

            String cle = mockMvc.perform(post("/api/licence/cle").contentType(MediaType.APPLICATION_JSON)
                            .content("{\"codeEnrolement\":\"" + code + "\"}"))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            cleApi = json.readTree(cle).path("cleApi").asText();
            assertThat(cleApi).isNotBlank();

            JsonNode lu = json.readTree(mockMvc.perform(get("/api/licence/partenaire-principal")
                            .header(LicenceApiKeyAuthFilter.HEADER, cleApi))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
            assertThat(lu.path("siren").asText()).isEqualTo(siren);
            assertThat(lu.path("raisonSociale").asText()).isEqualTo("Societe Bout En Bout");
            assertThat(lu.path("email").asText()).isEqualTo(email);

            // Le siege du principal est gratuit : ce PARTNER peut enroler un serveur client avec un jeton de son compte.
            JetonClient jeton = new JetonClient();
            jeton.setCompteId(comptes.findByLogin(a.login()).orElseThrow().getId());
            jeton.setCustomerId(601L);
            jeton.setCode("jeton-" + UUID.randomUUID());
            jeton.setExpireA(java.time.Instant.now().plus(1, java.time.temporal.ChronoUnit.HOURS));
            jeton.setUtilise(false);
            jetons.save(jeton);
            mockMvc.perform(post("/api/licence/enregistrer").contentType(MediaType.APPLICATION_JSON)
                            .content("{\"jeton\":\"" + jeton.getCode() + "\",\"identifiantInstallationStable\":\""
                                    + UUID.randomUUID() + "\"}"))
                    .andExpect(status().isOk());

            // Le serveur reel (role PARTNER) cree alors la societe principale a partir de ce qu'il vient de lire.
            role.setRole("PARTNER");
            assertThat(creation.creerSiAbsent(lu.path("siren").asText(), lu.path("raisonSociale").asText(),
                    lu.path("email").asText())).isEqualTo(CreationPartenairePrincipalService.Resultat.CREE);
            assertThat(jdbc.queryForObject("SELECT type FROM societes_identites WHERE siren = ?", String.class, siren))
                    .isEqualTo("PARTENAIRE");
        } finally {
            racine.detachAppender(journal);
            role.setRole("MASTER");
        }

        // Une seule fiche : la machine reelle a adopte la fiche reservee.
        LicenceServeur fiche = serveurs.findAll().stream()
                .filter(s -> siren.equals(s.getPartenairePrincipalSiren())).findFirst().orElseThrow();
        assertThat(comptes.findById(fiche.getCompteId()).orElseThrow().getNombreServeursAutorises()).isEqualTo(1);
        // Le principal adopte plus le serveur client enrole par jeton (retire au nettoyage via le compte).
        assertThat(serveurs.findByCompteId(fiche.getCompteId())).hasSize(2);
        assertThat(fiche.getIdentifiantInstallationStable()).isNotNull();

        for (ILoggingEvent e : journal.list) {
            String message = e.getFormattedMessage();
            assertThat(message).doesNotContain(motDePasse).doesNotContain(code).doesNotContain(cleApi);
        }
    }

    private DemandeServeur demande() {
        CompteLicence c = new CompteLicence();
        c.setLogin("compte-licence-" + UUID.randomUUID());
        c.setMotDePasseHash("x");
        c.setTypeAbonnement(CompteLicence.TypeAbonnement.ILLIMITE);
        c.setFrequence(CompteLicence.Frequence.MENSUEL);
        c.setNombreServeursAutorises(5);
        c.setActif(true);
        c = comptes.save(c);
        comptesCrees.add(c.getId());
        LicenceServeur s = new LicenceServeur();
        s.setCompteId(c.getId());
        s.setRole(ServerRole.PARTNER);
        s.setIdentifiantInstallationStable(UUID.randomUUID().toString());
        s.setStatut(LicenceServeur.LicenceServeurStatut.ACTIF);
        s = serveurs.save(s);
        serveursCrees.add(s.getId());
        DemandeServeur d = new DemandeServeur();
        d.setLicenceServeurId(s.getId());
        d.setSiren(siren);
        d.setRaisonSociale("Societe Bout En Bout");
        d.setEmail(email);
        d.setMotif("motif");
        d = demandes.saveAndFlush(d);
        demandesCreees.add(d.getId());
        return d;
    }
}
