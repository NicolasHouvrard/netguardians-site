package com.logicielpourtous.site.features.licence;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Conditional;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.logicielpourtous.site.features.commun.SurServeurNonMaitre;

/**
 * Cote serveur enrole : declenche {@link SynchronisationAdministrateurs#synchroniser()} peu apres le demarrage
 * puis toutes les 10 minutes (delai entre la fin d'un passage et le debut du suivant).
 *
 * <p>Bean cree seulement si {@code app.licence.master-url} est configure (meme condition que {@link
 * LicenceClient}) ET si {@code app.role}, interprete comme {@code ServerRoleProperties} le fait (absent ou invalide = MASTER), est different de {@code MASTER} (voir {@link SurServeurNonMaitre}) : le Maitre est la source de
 * la liste, il ne la synchronise pas sur lui-meme.
 *
 * <p>Aucune exception ne sort d'un passage : un echec est journalise et la planification continue.
 */
@Component
@Conditional(SurServeurNonMaitre.class)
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
