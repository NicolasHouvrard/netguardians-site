package com.logicielpourtous.site.features.licence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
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
