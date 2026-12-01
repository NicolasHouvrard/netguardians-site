package com.logicielpourtous.site.features.commun;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/** Normalisation et validation uniques des adresses (Maitre et serveurs enroles). */
class AdressesEmailTest {

    @Test
    void normalise_en_minuscules_sans_espaces_de_bord() {
        assertThat(AdressesEmail.normaliser("  Alice@Exemple.FR \t")).contains("alice@exemple.fr");
        String limite = "a".repeat(254 - "@b.fr".length()) + "@b.fr";
        assertThat(AdressesEmail.normaliser(limite)).contains(limite);
    }

    @Test
    void refuse_toute_adresse_invalide() {
        List<String> invalides = new ArrayList<>(List.of("", "   ", "sans-arobase", "a@@b", "x@y@z", "a b@c", "@c",
                "a@", "a".repeat(250) + "@b.fr",
                "nbsp\u00A0@x.org", "a@x.org\u00A0", "\u00A0a@x.org", "ligne\u2028@x.org",
                "zero\u200Blargeur@x.org", "nel\u0085@x.org", "tab\t@x.org", "ctl\u0007@x.org", "a@x\u202E.org"));
        invalides.add(null);
        for (String invalide : invalides) {
            assertThat(AdressesEmail.normaliser(invalide)).as("adresse %s", invalide).isEmpty();
        }
    }
}
