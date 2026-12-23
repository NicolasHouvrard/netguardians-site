package com.logicielpourtous.site.features.licence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.logicielpourtous.site.features.commun.ServerRole;

/**
 * Echec en cours d'approbation : tout est annule (aucun compte, aucun serveur, demande toujours RECUE). Classe non
 * transactionnelle pour que le retour arriere soit reel ; un e-mail invalide fait echouer la designation APRES l'ecriture du compte et du serveur.
 */
@SpringBootTest
class DemandeServeurApprobationEchecTest {

    @Autowired private DemandeServeurService service;
    @Autowired private DemandeServeurRepository demandes;
    @Autowired private LicenceServeurRepository serveurs;
    @Autowired private CompteLicenceRepository comptes;

    private Long demandeId;
    private Long serveurDemandeurId;
    private Long compteDemandeurId;

    @AfterEach
    void nettoyer() {
        if (demandeId != null) {
            demandes.deleteById(demandeId);
        }
        if (serveurDemandeurId != null) {
            serveurs.deleteById(serveurDemandeurId);
        }
        if (compteDemandeurId != null) {
            comptes.deleteById(compteDemandeurId);
        }
    }

    @Test
    void unEchecDeLaDesignationAnnuleLeCompteEtLeServeurEtLaDemandeResteRecue() {
        DemandeServeur d = demande();
        long comptesAvant = comptes.count();
        long serveursAvant = serveurs.count();

        assertThatThrownBy(() -> service.approuver(d.getId(), "admin")).isInstanceOf(RuntimeException.class);

        assertThat(comptes.count()).isEqualTo(comptesAvant);
        assertThat(serveurs.count()).isEqualTo(serveursAvant);
        DemandeServeur apres = demandes.findById(d.getId()).orElseThrow();
        assertThat(apres.getStatut()).isEqualTo(DemandeServeur.RECUE);
        assertThat(apres.getTraiteePar()).isNull();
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
        compteDemandeurId = c.getId();
        LicenceServeur s = new LicenceServeur();
        s.setCompteId(c.getId());
        s.setRole(ServerRole.PARTNER);
        s.setIdentifiantInstallationStable(UUID.randomUUID().toString());
        s.setStatut(LicenceServeur.LicenceServeurStatut.ACTIF);
        s = serveurs.save(s);
        serveurDemandeurId = s.getId();
        DemandeServeur d = new DemandeServeur();
        d.setLicenceServeurId(s.getId());
        d.setSiren(DemandeServeurApprobationTest.sirenValide());
        d.setRaisonSociale("Societe Echec");
        // E-mail invalide : la designation du principal echoue APRES l'ecriture du compte et du serveur.
        d.setEmail("pas-un-email");
        d.setMotif("motif");
        d = demandes.saveAndFlush(d);
        demandeId = d.getId();
        return d;
    }
}
