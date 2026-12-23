package com.logicielpourtous.site.features.licence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Import;

import com.logicielpourtous.site.features.commun.ServerRole;

/** La garde {@link ApprobationServeur} est remplacable : une garde qui refuse empeche toute ecriture. */
@SpringBootTest
@Import(DemandeServeurApprobationGardeTest.GardeRefusante.class)
class DemandeServeurApprobationGardeTest {

    @Autowired private DemandeServeurService service;
    @Autowired private DemandeServeurRepository demandes;
    @Autowired private LicenceServeurRepository serveurs;
    @Autowired private CompteLicenceRepository comptes;

    @TestConfiguration
    static class GardeRefusante {
        @Bean
        @Primary
        ApprobationServeur gardeQuiRefuse() {
            return demande -> false;
        }
    }

    private Long demandeId;
    private Long serveurId;
    private Long compteId;

    @AfterEach
    void nettoyer() {
        if (demandeId != null) {
            demandes.deleteById(demandeId);
        }
        if (serveurId != null) {
            serveurs.deleteById(serveurId);
        }
        if (compteId != null) {
            comptes.deleteById(compteId);
        }
    }

    @Test
    void uneGardeQuiRefuseEmpecheToutEcriture() {
        CompteLicence c = new CompteLicence();
        c.setLogin("compte-licence-" + UUID.randomUUID());
        c.setMotDePasseHash("x");
        c.setTypeAbonnement(CompteLicence.TypeAbonnement.ILLIMITE);
        c.setFrequence(CompteLicence.Frequence.MENSUEL);
        c.setNombreServeursAutorises(5);
        c.setActif(true);
        c = comptes.save(c);
        compteId = c.getId();
        LicenceServeur s = new LicenceServeur();
        s.setCompteId(c.getId());
        s.setRole(ServerRole.PARTNER);
        s.setIdentifiantInstallationStable(UUID.randomUUID().toString());
        s.setStatut(LicenceServeur.LicenceServeurStatut.ACTIF);
        s = serveurs.save(s);
        serveurId = s.getId();
        DemandeServeur d = new DemandeServeur();
        d.setLicenceServeurId(s.getId());
        d.setSiren(DemandeServeurApprobationTest.sirenValide());
        d.setRaisonSociale("Societe Gardee");
        d.setEmail("contact@exemple.test");
        d.setMotif("motif");
        d = demandes.saveAndFlush(d);
        demandeId = d.getId();
        long comptesAvant = comptes.count();
        long serveursAvant = serveurs.count();
        Long id = d.getId();

        assertThatThrownBy(() -> service.approuver(id, "admin")).isInstanceOf(IllegalStateException.class);

        assertThat(comptes.count()).isEqualTo(comptesAvant);
        assertThat(serveurs.count()).isEqualTo(serveursAvant);
        assertThat(demandes.findById(id).orElseThrow().getStatut()).isEqualTo(DemandeServeur.RECUE);
    }
}
