package com.logicielpourtous.site.features.user;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Conditional;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.logicielpourtous.site.features.commun.SurServeurNonMaitre;

/**
 * Serveur enrole (jamais le Maitre, voir {@link SurServeurNonMaitre}) : declenche
 * {@link CreationCompteDistante#rafraichirEnAttente()} peu apres le demarrage puis toutes les 10 minutes (delai entre
 * la fin d'un passage et le debut du suivant), comme la synchronisation des administrateurs federes.
 *
 * <p>Aucune exception ne sort d'un passage : un echec est journalise et la planification continue.
 */
@Component
@Conditional(SurServeurNonMaitre.class)
public class CreationsComptesEnAttenteScheduler {

    static final long INTERVALLE_MS = 10 * 60 * 1000L;
    static final long DELAI_INITIAL_MS = 30_000L;

    private static final Logger log = LoggerFactory.getLogger(CreationsComptesEnAttenteScheduler.class);

    private final CreationCompteDistante creations;

    public CreationsComptesEnAttenteScheduler(CreationCompteDistante creations) {
        this.creations = creations;
    }

    @Scheduled(fixedDelay = INTERVALLE_MS, initialDelay = DELAI_INITIAL_MS)
    public void rafraichir() {
        try {
            creations.rafraichirEnAttente();
        } catch (RuntimeException e) {
            log.warn("Créations de comptes en attente : passage planifié en échec ({})", e.getClass().getSimpleName());
        }
    }
}
