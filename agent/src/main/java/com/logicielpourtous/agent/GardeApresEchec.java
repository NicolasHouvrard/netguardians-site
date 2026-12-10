package com.logicielpourtous.agent;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Pause apres l'echec d'une bascule : la MEME version n'est pas retentee avant
 * {@code app.agent.convergence.pause-apres-echec-minutes} (30 par defaut), pour que la
 * verification periodique ne relance pas une bascule vouee a l'echec toutes les 10 minutes.
 *
 * <p>Un seul couple (version, instant) est retenu : une autre version n'est jamais bloquee, et un
 * echec de cette autre version remplace le precedent. Etat en memoire seulement : un redemarrage
 * de l'Agent l'efface (nouvel essai immediat, accepte par la specification).
 */
@Component
public class GardeApresEchec {

    private static final Logger log = LoggerFactory.getLogger(GardeApresEchec.class);
    static final long PAUSE_PAR_DEFAUT_MINUTES = 30;

    private final Clock horloge;
    private final Duration pause;

    private String versionEnEchec;
    private Instant instantEchec;

    public GardeApresEchec(Clock horloge,
                           @Value("${app.agent.convergence.pause-apres-echec-minutes:30}") long minutes) {
        this.horloge = horloge;
        if (minutes <= 0) {
            // Une pause nulle ou negative ferait retenter une bascule vouee a l'echec a chaque cycle.
            log.warn("Agent : app.agent.convergence.pause-apres-echec-minutes={} invalide (doit etre > 0), "
                    + "valeur par defaut utilisee : {} min", minutes, PAUSE_PAR_DEFAUT_MINUTES);
            minutes = PAUSE_PAR_DEFAUT_MINUTES;
        }
        this.pause = Duration.ofMinutes(minutes);
    }

    /** Vrai si CETTE version a echoue il y a moins de la duree de pause. */
    synchronized boolean enPause(String version) {
        return reprise(version) != null;
    }

    /** Heure du prochain essai de cette version, ou {@code null} si elle n'est pas en pause. */
    synchronized Instant reprise(String version) {
        if (versionEnEchec == null || !versionEnEchec.equals(version)) {
            return null;
        }
        Instant reprise = instantEchec.plus(pause);
        return horloge.instant().isBefore(reprise) ? reprise : null;
    }

    /** Memorise l'echec de cette version maintenant (remplace tout echec precedent). */
    synchronized void noterEchec(String version) {
        this.versionEnEchec = version;
        this.instantEchec = horloge.instant();
    }

    /** Efface toute pause apres une bascule reussie. */
    synchronized void noterSucces() {
        this.versionEnEchec = null;
        this.instantEchec = null;
    }
}
