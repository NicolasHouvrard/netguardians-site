package com.logicielpourtous.site.features.licence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;

/** Regles du service : normalisation, validation, plafond de 200, doublon, appartenance au compte. */
@SpringBootTest
@Transactional
class AdministrateurFedereServiceTest {

    @Autowired private AdministrateurFedereService service;
    @Autowired private AdministrateurFedereRepository repository;
    @Autowired private CompteLicenceRepository compteLicenceRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private LicenceServeurRepository licenceServeurRepository;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void ajout_normalise_en_minuscules_et_refuse_un_email_invalide() {
        Long compte = nouveauCompte();
        service.ajouter(compte, "  Alice@Exemple.FR ", "admin@x.fr");
        assertThat(repository.findEmailsByCompteId(compte)).containsExactly("alice@exemple.fr");

        for (String invalide : new String[] {"", "   ", "sans-arobase", "a@@b", "a b@c", "@c", "a@", null,
                "a".repeat(250) + "@b.fr"}) {
            assertThatThrownBy(() -> service.ajouter(compte, invalide, "admin@x.fr"))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(repository.findEmailsByCompteId(compte)).hasSize(1);
    }

    @Test
    void refuse_les_espaces_et_controles_unicode_comme_les_serveurs() {
        Long compte = nouveauCompte();
        for (String invalide : new String[] {"nbsp\u00A0@exemple.fr", "a@exemple.fr\u00A0", "ligne\u2028@exemple.fr",
                "zero\u200Blargeur@exemple.fr"}) {
            assertThatThrownBy(() -> service.ajouter(compte, invalide, "admin@x.fr"))
                    .as("adresse %s", invalide)
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(repository.findEmailsByCompteId(compte)).isEmpty();
    }

    @Test
    void un_email_de_254_caracteres_est_accepte() {
        Long compte = nouveauCompte();
        String email = "a".repeat(254 - "@b.fr".length()) + "@b.fr";
        service.ajouter(compte, email, "admin@x.fr");
        assertThat(repository.findEmailsByCompteId(compte)).containsExactly(email);
    }

    @Test
    void un_doublon_est_ignore_sans_erreur() {
        Long compte = nouveauCompte();
        service.ajouter(compte, "bob@exemple.fr", "admin@x.fr");
        service.ajouter(compte, "BOB@Exemple.fr", "admin@x.fr");
        assertThat(repository.findEmailsByCompteId(compte)).containsExactly("bob@exemple.fr");
    }

    @Test
    void le_doublon_est_ignore_meme_quand_la_liste_est_pleine() {
        Long compte = nouveauCompte();
        for (int i = 0; i < AdministrateurFedereService.MAX_PAR_COMPTE; i++) {
            service.ajouter(compte, "u" + i + "@exemple.fr", "admin@x.fr");
        }
        service.ajouter(compte, "U0@exemple.fr", "admin@x.fr");
        assertThat(repository.findEmailsByCompteId(compte)).hasSize(AdministrateurFedereService.MAX_PAR_COMPTE);
    }

    @Test
    void plus_de_200_administrateurs_est_refuse() {
        Long compte = nouveauCompte();
        for (int i = 0; i < 200; i++) {
            service.ajouter(compte, "u" + i + "@exemple.fr", "admin@x.fr");
        }
        assertThatThrownBy(() -> service.ajouter(compte, "de-trop@exemple.fr", "admin@x.fr"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(repository.findEmailsByCompteId(compte)).hasSize(200);
    }

    @Test
    void retirer_n_agit_que_sur_le_compte_vise() {
        Long compteA = nouveauCompte();
        Long compteB = nouveauCompte();
        service.ajouter(compteB, "carol@exemple.fr", "admin@x.fr");
        Long idDeB = repository.findAll().stream()
                .filter(a -> compteB.equals(a.getCompteLicenceId())).findFirst().orElseThrow().getId();

        assertThatThrownBy(() -> service.retirer(compteA, idDeB, "admin@x.fr"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(repository.findById(idDeB)).isPresent();

        service.retirer(compteB, idDeB, "admin@x.fr");
        assertThat(repository.findById(idDeB)).isEmpty();
    }

    @Test
    void la_portee_refuse_un_serveur_d_un_autre_compte() {
        Long compteA = nouveauCompte();
        Long compteB = nouveauCompte();
        service.ajouter(compteA, "dana@exemple.fr", "admin@x.fr");
        Long adminId = repository.findByCompteId(compteA).get(0).getId();
        Long serveurA = nouveauServeur(compteA);
        nouveauServeur(compteA); // second serveur : {serveurA} reste un vrai sous-ensemble
        Long serveurB = nouveauServeur(compteB);

        assertThatThrownBy(() -> service.definirPortee(compteA, adminId, Set.of(serveurA, serveurB), "admin@x.fr"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(portee(adminId)).isZero();

        service.definirPortee(compteA, adminId, Set.of(serveurA), "admin@x.fr");
        assertThat(portee(adminId)).isEqualTo(1);
        // Ensemble vide = tous les serveurs : plus aucune ligne.
        service.definirPortee(compteA, adminId, Set.of(), "admin@x.fr");
        assertThat(portee(adminId)).isZero();
        // Un administrateur d'un autre compte est introuvable.
        assertThatThrownBy(() -> service.definirPortee(compteB, adminId, Set.of(serveurB), "admin@x.fr"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void retirer_un_administrateur_supprime_sa_portee() {
        Long compte = nouveauCompte();
        service.ajouter(compte, "eli@exemple.fr", "admin@x.fr");
        Long adminId = repository.findByCompteId(compte).get(0).getId();
        nouveauServeur(compte); // second serveur : la portee choisie reste un vrai sous-ensemble
        service.definirPortee(compte, adminId, Set.of(nouveauServeur(compte)), "admin@x.fr");
        assertThat(portee(adminId)).isEqualTo(1);

        service.retirer(compte, adminId, "admin@x.fr");
        assertThat(portee(adminId)).isZero();
    }

    @Test
    void cocher_tous_les_serveurs_non_revoques_stocke_une_portee_vide() {
        Long compte = nouveauCompte();
        service.ajouter(compte, "ivo@exemple.fr", "admin@x.fr");
        Long adminId = repository.findByCompteId(compte).get(0).getId();
        Long s1 = nouveauServeur(compte);
        Long s2 = nouveauServeur(compte);

        service.definirPortee(compte, adminId, Set.of(s1), "admin@x.fr");
        assertThat(portee(adminId)).isEqualTo(1);
        service.definirPortee(compte, adminId, Set.of(s1, s2), "admin@x.fr");
        assertThat(portee(adminId)).isZero();

        // Un serveur revoque ne compte pas : tous les non revoques coches = tous.
        Long revoque = nouveauServeur(compte);
        LicenceServeur r = licenceServeurRepository.findById(revoque).orElseThrow();
        r.setStatut(LicenceServeur.LicenceServeurStatut.REVOQUE);
        licenceServeurRepository.save(r);
        service.definirPortee(compte, adminId, Set.of(s1), "admin@x.fr");
        assertThat(portee(adminId)).isEqualTo(1);
        service.definirPortee(compte, adminId, Set.of(s1, s2), "admin@x.fr");
        assertThat(portee(adminId)).isZero();
    }

    private long portee(Long adminId) {
        repository.flush(); // ecrit les changements Hibernate avant la lecture SQL directe
        return jdbc.queryForObject(
                "select count(*) from administrateur_federe_serveur where administrateur_id = ?", Long.class, adminId);
    }

    private Long nouveauServeur(Long compteId) {
        LicenceServeur s = new LicenceServeur();
        s.setCompteId(compteId);
        s.setRole(com.logicielpourtous.site.features.commun.ServerRole.PARTNER);
        s.setIdentifiantInstallationStable(UUID.randomUUID().toString());
        s.setStatut(LicenceServeur.LicenceServeurStatut.ACTIF);
        return licenceServeurRepository.save(s).getId();
    }

    private Long nouveauCompte() {
        CompteLicence compte = new CompteLicence();
        compte.setLogin("compte-adm-" + UUID.randomUUID());
        compte.setMotDePasseHash(passwordEncoder.encode("x"));
        compte.setTypeAbonnement(CompteLicence.TypeAbonnement.ILLIMITE);
        compte.setFrequence(CompteLicence.Frequence.MENSUEL);
        compte.setNombreServeursAutorises(1);
        return compteLicenceRepository.save(compte).getId();
    }
}
