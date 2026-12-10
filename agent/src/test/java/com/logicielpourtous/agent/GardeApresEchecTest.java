package com.logicielpourtous.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

/** {@link GardeApresEchec} sur une horloge dont l'instant est modifiable par le test. */
class GardeApresEchecTest {

    private static final Instant DEPART = Instant.parse("2026-12-10T08:00:00Z");

    private final HorlogeMutable horloge = new HorlogeMutable(DEPART);
    private final GardeApresEchec garde = new GardeApresEchec(horloge, 30);

    @Test
    void apresUnEchec_laMemeVersionEstEnPause() {
        assertThat(garde.enPause("v1.36")).isFalse();

        garde.noterEchec("v1.36");

        assertThat(garde.enPause("v1.36")).isTrue();
        horloge.avancer(Duration.ofMinutes(29));
        assertThat(garde.enPause("v1.36")).isTrue();
    }

    @Test
    void apres30Minutes_laVersionEstDeNouveauEssayee() {
        garde.noterEchec("v1.36");

        horloge.avancer(Duration.ofMinutes(30));

        assertThat(garde.enPause("v1.36")).isFalse();
        assertThat(garde.reprise("v1.36")).isNull();
    }

    @Test
    void unEchecDeV_nebloquePasW() {
        garde.noterEchec("v1.36");

        assertThat(garde.enPause("v1.37")).isFalse();
        assertThat(garde.reprise("v1.37")).isNull();

        // Un echec de W remplace celui de V : V n'est plus bloquee.
        garde.noterEchec("v1.37");
        assertThat(garde.enPause("v1.37")).isTrue();
        assertThat(garde.enPause("v1.36")).isFalse();
    }

    @Test
    void unSucces_effaceLaPause() {
        garde.noterEchec("v1.36");

        garde.noterSucces();

        assertThat(garde.enPause("v1.36")).isFalse();
        assertThat(garde.reprise("v1.36")).isNull();
    }

    @Test
    void reprise_donneLHeureDuProchainEssai() {
        horloge.avancer(Duration.ofMinutes(5));
        garde.noterEchec("v1.36");

        assertThat(garde.reprise("v1.36")).isEqualTo(DEPART.plus(Duration.ofMinutes(35)));

        // Un nouvel echec de la meme version repousse la reprise.
        horloge.avancer(Duration.ofMinutes(10));
        garde.noterEchec("v1.36");
        assertThat(garde.reprise("v1.36")).isEqualTo(DEPART.plus(Duration.ofMinutes(45)));
    }

    @Test
    void pauseConfigurable() {
        GardeApresEchec gardeCourte = new GardeApresEchec(horloge, 5);
        gardeCourte.noterEchec("v1.36");

        horloge.avancer(Duration.ofMinutes(4));
        assertThat(gardeCourte.enPause("v1.36")).isTrue();
        horloge.avancer(Duration.ofMinutes(1));
        assertThat(gardeCourte.enPause("v1.36")).isFalse();
    }

    @Test
    void pauseInvalide_retombeSur30Minutes() {
        for (long invalide : new long[] {0, -5}) {
            GardeApresEchec gardeMalConfiguree = new GardeApresEchec(horloge, invalide);
            gardeMalConfiguree.noterEchec("v1.36");

            assertThat(gardeMalConfiguree.reprise("v1.36")).isEqualTo(horloge.instant().plus(Duration.ofMinutes(30)));
            horloge.avancer(Duration.ofMinutes(29));
            assertThat(gardeMalConfiguree.enPause("v1.36")).isTrue();
            horloge.avancer(Duration.ofMinutes(1));
            assertThat(gardeMalConfiguree.enPause("v1.36")).isFalse();
        }
    }

    /** Horloge de test : l'instant courant ne change que sur demande. Reutilisee par d'autres tests. */
    static final class HorlogeMutable extends Clock {

        private volatile Instant maintenant;

        HorlogeMutable(Instant depart) {
            this.maintenant = depart;
        }

        void avancer(Duration duree) {
            maintenant = maintenant.plus(duree);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return maintenant;
        }
    }
}
