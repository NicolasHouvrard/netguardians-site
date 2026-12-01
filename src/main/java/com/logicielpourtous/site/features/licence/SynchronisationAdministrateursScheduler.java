package com.logicielpourtous.site.features.licence;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Cote serveur enrole : declenche {@link SynchronisationAdministrateurs#synchroniser()} peu apres le demarrage
 * puis toutes les 10 minutes (delai entre la fin d'un passage et le debut du suivant).
 *
 * <p>Bean cree seulement si {@code app.licence.master-url} est configure (meme condition que {@link
 * LicenceClient}) ET si {@code app.role} est renseigne et different de {@code MASTER} : le Maitre est la source de
 * la liste, il ne la synchronise pas sur lui-meme.
 *
 * <p>Aucune exception ne sort d'un passage : un echec est journalise et la planification continue.
 */
@Component
@ConditionalOnProperty(name = "app.licence.master-url")
@ConditionalOnExpression("!'${app.role:MASTER}'.isBlank() and !'${app.role:MASTER}'.trim().equalsIgnoreCase('MASTER')")
public class SynchronisationAdministrateursScheduler {

    static final long INTERVALLE_MS = 10 * 60 * 1000L;
    static final long DELAI_INITIAL_MS = 15_000L;

    private static final Logger log = LoggerFactory.getLogger(SynchronisationAdministrateursScheduler.class);

    private final SynchronisationAdministrateurs synchronisation;

    public SynchronisationAdministrateursScheduler(SynchronisationAdministrateurs synchronisation) {
        this.synchronisation = synchronisation;
    }

    @Scheduled(fixedDelay = INTERVALLE_MS, initialDelay = DELAI_INITIAL_MS)
    public void synchroniser() {
        try {
            synchronisation.synchroniser();
        } catch (RuntimeException e) {
            log.warn("Administrateurs fédérés : passage planifié en échec ({})", e.getClass().getSimpleName());
        }
    }
}
