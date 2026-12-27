package com.logicielpourtous.site.features.clients;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/** Modele de droits de depart d'un nouveau partenaire. */
@SpringBootTest
class ModeleDroitsPartenaireServiceTest {

    private static final Set<String> INITIAL = Set.of("clients.lire", "clients.creer", "clients.entrer",
            "demandes.lire", "demandes.creer", "demandes.traiter");

    @Autowired private ModeleDroitsPartenaireService modele;

    /** Etat de depart connu, quel que soit ce qu'un test precedent a laisse dans la base partagee. */
    @org.junit.jupiter.api.BeforeEach
    void partirDuModeleInitial() {
        modele.remplacer(INITIAL);
    }

    @AfterEach
    void restaurer() {
        modele.remplacer(INITIAL);
    }

    @Test
    void droitsRenvoieLeModeleCourant() {
        modele.remplacer(Set.of("clients.lire", "demandes.lire"));
        assertThat(modele.droits()).containsExactlyInAnyOrder("clients.lire", "demandes.lire");
    }

    @Test
    void remplacerNeLaisseQueLesNouveauxDroits() {
        modele.remplacer(Set.of("clients.lire"));
        assertThat(modele.droits()).containsExactly("clients.lire");
    }

    @Test
    void unDroitInvalideLeveUneExceptionEtLeModeleResteInchange() {
        assertThatThrownBy(() -> modele.remplacer(Set.of("clients.lire", "Mauvais Droit")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(modele.droits()).containsExactlyInAnyOrderElementsOf(INITIAL);
    }

    @Test
    void unEnsembleVideEstRefuse() {
        assertThatThrownBy(() -> modele.remplacer(Set.of())).isInstanceOf(IllegalArgumentException.class);
        assertThat(modele.droits()).containsExactlyInAnyOrderElementsOf(INITIAL);
    }
}
