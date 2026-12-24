package com.logicielpourtous.site.features.licence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.clients.CapaciteSociete;
import com.logicielpourtous.site.features.clients.CapaciteSocieteRepository;
import com.logicielpourtous.site.features.clients.TypeCapacite;
import com.logicielpourtous.site.features.commun.ServerRole;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.identite.NumerosSociete;

/** Designation du partenaire principal d'un serveur par le Maitre (SIREN valide, normalise, efface par vide). */
@SpringBootTest
@Transactional
class PartenairePrincipalMaitreServiceTest {

    @Autowired private PartenairePrincipalMaitreService service;
    @Autowired private LicenceServeurRepository licenceServeurRepository;
    @Autowired private CapaciteSocieteRepository capacites;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void definirEnregistreLeSirenNormalise() {
        LicenceServeur s = serveur();

        service.definir(s.getId(), "732 829 320", "Dupont SARL", "a@b.fr", "admin@x.fr");

        assertThat(relu(s).getPartenairePrincipalSiren()).isEqualTo("732829320");
    }

    @Test
    void unSirenInvalideEstRefuseEtRienNEstEcrit() {
        LicenceServeur s = serveur();
        service.definir(s.getId(), "732829320", "Dupont SARL", "a@b.fr", "admin@x.fr");

        for (String mauvais : new String[] {"123456789", "12345", "abcdefghi", "7328293201"}) {
            assertThatThrownBy(() -> service.definir(s.getId(), mauvais, "Dupont SARL", "a@b.fr", "admin@x.fr"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("SIREN invalide.");
        }
        assertThat(relu(s).getPartenairePrincipalSiren()).isEqualTo("732829320");
    }

    @Test
    void unSirenDejaPrincipalAilleursEstRefuseEtRienNEstEcrit() {
        LicenceServeur premier = serveur();
        LicenceServeur second = serveur();
        service.definir(premier.getId(), "732829320", "Dupont SARL", "a@b.fr", "admin@x.fr");

        assertThatThrownBy(() -> service.definir(second.getId(), "732 829 320", "Autre SARL", "c@d.fr", "admin@x.fr"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("déjà partenaire principal");

        assertThat(relu(second).getPartenairePrincipalSiren()).isNull();
        assertThat(relu(premier).getPartenairePrincipalSiren()).isEqualTo("732829320");
    }

    @Test
    void redesignerLeMemeSirenSurLeMemeServeurResteAutorise() {
        LicenceServeur s = serveur();
        service.definir(s.getId(), "732829320", "Dupont SARL", "a@b.fr", "admin@x.fr");

        service.definir(s.getId(), "732829320", "Dupont SAS", "e@f.fr", "admin@x.fr");

        assertThat(relu(s).getPartenairePrincipalRaisonSociale()).isEqualTo("Dupont SAS");
    }

    @Test
    void unSirenDUnServeurRevoqueEstLibre() {
        LicenceServeur ancien = serveur();
        service.definir(ancien.getId(), "732829320", "Dupont SARL", "a@b.fr", "admin@x.fr");
        ancien.setStatut(LicenceServeur.LicenceServeurStatut.REVOQUE);
        licenceServeurRepository.saveAndFlush(ancien);
        LicenceServeur nouveau = serveur();

        service.definir(nouveau.getId(), "732829320", "Dupont SARL", "a@b.fr", "admin@x.fr");

        assertThat(relu(nouveau).getPartenairePrincipalSiren()).isEqualTo("732829320");
    }

    @Test
    void videEfface() {
        LicenceServeur s = serveur();
        service.definir(s.getId(), "732829320", "Dupont SARL", "a@b.fr", "admin@x.fr");

        service.definir(s.getId(), "  ", null, null, "admin@x.fr");
        assertThat(relu(s).getPartenairePrincipalSiren()).isNull();

        service.definir(s.getId(), "732829320", "Dupont SARL", "a@b.fr", "admin@x.fr");
        service.definir(s.getId(), null, null, null, "admin@x.fr");
        assertThat(relu(s).getPartenairePrincipalSiren()).isNull();
    }

    @Test
    void definirEnregistreSirenRaisonSocialeEtEmail() {
        LicenceServeur s = serveur();

        service.definir(s.getId(), "732 829 320", "  Dupont SARL ", " contact@dupont.fr ", "admin@x.fr");

        LicenceServeur relu = relu(s);
        assertThat(relu.getPartenairePrincipalSiren()).isEqualTo("732829320");
        assertThat(relu.getPartenairePrincipalRaisonSociale()).isEqualTo("Dupont SARL");
        assertThat(relu.getPartenairePrincipalEmail()).isEqualTo("contact@dupont.fr");
    }

    @Test
    void emailInvalideEstRefuse() {
        LicenceServeur s = serveur();
        service.definir(s.getId(), "732829320", "Dupont SARL", "contact@dupont.fr", "admin@x.fr");

        for (String mauvais : new String[] {"pas-un-email", "a@b", "a b@c.fr", "@c.fr", "a@@c.fr",
                "a".repeat(251) + "@c.fr"}) {
            assertThatThrownBy(() -> service.definir(s.getId(), "732829320", "Dupont SARL", mauvais, "admin@x.fr"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("E-mail du partenaire principal invalide.");
        }
        assertThatThrownBy(() -> service.definir(s.getId(), "732829320", "x".repeat(256), "a@b.fr", "admin@x.fr"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Raison sociale du partenaire principal trop longue (255 caractères maximum).");
        assertThat(relu(s).getPartenairePrincipalEmail()).isEqualTo("contact@dupont.fr");
        assertThat(relu(s).getPartenairePrincipalRaisonSociale()).isEqualTo("Dupont SARL");
    }

    @Test
    void sirenSansEmailOuSansRaisonSocialeEstRefuse() {
        LicenceServeur s = serveur();

        assertThatThrownBy(() -> service.definir(s.getId(), "732829320", "Dupont SARL", " ", "admin@x.fr"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("La raison sociale et l'e-mail du partenaire principal sont obligatoires avec un SIREN.");
        assertThatThrownBy(() -> service.definir(s.getId(), "732829320", null, "a@b.fr", "admin@x.fr"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("La raison sociale et l'e-mail du partenaire principal sont obligatoires avec un SIREN.");
        // Une raison sociale ou un e-mail sans SIREN n'a pas de sens non plus.
        assertThatThrownBy(() -> service.definir(s.getId(), null, "Dupont SARL", null, "admin@x.fr"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(relu(s).getPartenairePrincipalSiren()).isNull();
        assertThat(relu(s).getPartenairePrincipalEmail()).isNull();
    }

    @Test
    void toutVideEfface() {
        LicenceServeur s = serveur();
        service.definir(s.getId(), "732829320", "Dupont SARL", "contact@dupont.fr", "admin@x.fr");

        service.definir(s.getId(), " ", " ", null, "admin@x.fr");

        LicenceServeur relu = relu(s);
        assertThat(relu.getPartenairePrincipalSiren()).isNull();
        assertThat(relu.getPartenairePrincipalRaisonSociale()).isNull();
        assertThat(relu.getPartenairePrincipalEmail()).isNull();
    }

    @Test
    void serveurInconnuDonneUneErreur() {
        assertThatThrownBy(() -> service.definir(987654321L, "732829320", "Dupont SARL", "a@b.fr", "admin@x.fr"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Serveur introuvable.");
    }

    @Test
    void partenairesConnusExclutSansCapaciteOuSansSiren() {
        Tenant proprietaire = new Tenant();
        proprietaire.setName("Proprietaire " + UUID.randomUUID());
        proprietaire.setSchemaName("t_pp_" + UUID.randomUUID().toString().replace("-", ""));
        proprietaire = tenantRepository.saveAndFlush(proprietaire);

        String sirenAvecTenant = sirenValide();
        String sirenSansTenant = sirenValide();
        String sirenSansCapacite = sirenValide();
        String sirenClientSeul = sirenValide();
        Long avecTenant = societe(sirenAvecTenant, proprietaire.getId());
        Long sansTenant = societe(sirenSansTenant, null);
        Long sansCapacite = societe(sirenSansCapacite, null);
        Long clientSeul = societe(sirenClientSeul, null);
        Long sansSiren = societe(null, null);
        capacite(avecTenant, TypeCapacite.PARTENAIRE);
        capacite(sansTenant, TypeCapacite.PARTENAIRE);
        capacite(clientSeul, TypeCapacite.CLIENT);
        capacite(sansSiren, TypeCapacite.PARTENAIRE);

        var connus = service.partenairesConnus();

        assertThat(connus).contains(
                new PartenairePrincipalMaitreService.PartenaireConnu(sirenAvecTenant, proprietaire.getName()),
                new PartenairePrincipalMaitreService.PartenaireConnu(sirenSansTenant, sirenSansTenant));
        assertThat(connus).extracting(PartenairePrincipalMaitreService.PartenaireConnu::siren)
                .doesNotContain(sirenSansCapacite, sirenClientSeul)
                .doesNotContainNull();
        assertThat(sansCapacite).isNotNull();
    }

    private LicenceServeur serveur() {
        LicenceServeur s = new LicenceServeur();
        s.setRole(ServerRole.PARTNER);
        s.setIdentifiantInstallationStable(UUID.randomUUID().toString());
        s.setAdresseDeclaree("100.64.8.8");
        s.setStatut(LicenceServeur.LicenceServeurStatut.ACTIF);
        return licenceServeurRepository.saveAndFlush(s);
    }

    private LicenceServeur relu(LicenceServeur s) {
        return licenceServeurRepository.findById(s.getId()).orElseThrow();
    }

    private Long societe(String siren, Long proprietaireTenantId) {
        return jdbc.queryForObject(
                "INSERT INTO societes_identites (siren, tva, type, proprietaire_tenant_id) VALUES (?, ?, 'CLIENT', ?) RETURNING id",
                Long.class, siren, "FRPP" + UUID.randomUUID().toString().replace("-", "").substring(0, 12), proprietaireTenantId);
    }

    private void capacite(Long societeId, TypeCapacite type) {
        CapaciteSociete c = new CapaciteSociete();
        c.setSocieteId(societeId);
        c.setCapacite(type);
        capacites.saveAndFlush(c);
    }

    /** SIREN aleatoire valide au sens de Luhn (8 chiffres + cle de controle). */
    static String sirenValide() {
        while (true) {
            String base = String.format("%08d", ThreadLocalRandom.current().nextInt(10_000_000, 99_999_999));
            for (int cle = 0; cle < 10; cle++) {
                String s = base + cle;
                if (NumerosSociete.sirenValide(s)) {
                    return s;
                }
            }
        }
    }
}
