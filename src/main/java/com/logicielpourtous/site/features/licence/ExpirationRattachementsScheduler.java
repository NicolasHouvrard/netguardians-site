package com.logicielpourtous.site.features.licence;

import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Conditional;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.logicielpourtous.site.features.commun.SurMaitre;

/**
 * Maitre : toutes les heures, les demandes d'acceptation de rattachement dont la date d'expiration (7 jours apres
 * l'envoi) est depassee passent a {@code EXPIRE} et perdent leur jeton. Une seule ecriture conditionnelle : sans effet
 * si elle est rejouee, ou executee en meme temps par deux instances (bleu-vert). La page d'acceptation verifie de
 * toute facon la date elle-meme entre deux passages.
 * <p>
 * Aucune exception ne sort d'un passage : un echec est journalise et la planification continue.
 */
@Component
@Conditional(SurMaitre.class)
public class ExpirationRattachementsScheduler {

    static final long INTERVALLE_MS = 60 * 60 * 1000L;
    static final long DELAI_INITIAL_MS = 60_000L;

    private static final Logger log = LoggerFactory.getLogger(ExpirationRattachementsScheduler.class);

    private final RattachementCompteRepository rattachements;

    public ExpirationRattachementsScheduler(RattachementCompteRepository rattachements) {
        this.rattachements = rattachements;
    }

    @Scheduled(fixedDelay = INTERVALLE_MS, initialDelay = DELAI_INITIAL_MS)
    public void expirer() {
        try {
            int expirees = expirerAvant(Instant.now());
            if (expirees > 0) {
                log.info("Demandes de rattachement expirées : {}", expirees);
            }
        } catch (RuntimeException e) {
            log.warn("Expiration des demandes de rattachement en échec ({})", e.getClass().getSimpleName());
        }
    }

    /** Expire les demandes en attente dont la date est depassee a {@code maintenant} ; renvoie leur nombre. */
    int expirerAvant(Instant maintenant) {
        return rattachements.expirerAvant(RattachementCompte.Etat.EN_ATTENTE_ACCEPTATION,
                RattachementCompte.Etat.EXPIRE, maintenant);
    }
}
