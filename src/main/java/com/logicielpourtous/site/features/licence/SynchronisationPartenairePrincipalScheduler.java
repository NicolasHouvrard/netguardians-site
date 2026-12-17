package com.logicielpourtous.site.features.licence;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Conditional;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.logicielpourtous.site.features.commun.SurServeurNonMaitre;

/**
 * Cote serveur enrole : declenche {@link SynchronisationPartenairePrincipal#synchroniser()} peu apres le demarrage
 * puis toutes les 10 minutes (delai entre la fin d'un passage et le debut du suivant).
 *
 * <p>Bean cree seulement si {@code app.licence.master-url} est configure ET si le role n'est pas {@code MASTER} (voir
 * {@link SurServeurNonMaitre}) : le Maitre est la source de la valeur, il ne la tire pas de lui-meme.
 *
 * <p>Aucune exception ne sort d'un passage : un echec est journalise et la planification continue.
 */
@Component
@Conditional(SurServeurNonMaitre.class)
public class SynchronisationPartenairePrincipalScheduler {

    static final long INTERVALLE_MS = 10 * 60 * 1000L;
    static final long DELAI_INITIAL_MS = 20_000L;

    private static final Logger log = LoggerFactory.getLogger(SynchronisationPartenairePrincipalScheduler.class);

    private final SynchronisationPartenairePrincipal synchronisation;

    public SynchronisationPartenairePrincipalScheduler(SynchronisationPartenairePrincipal synchronisation) {
        this.synchronisation = synchronisation;
    }

    @Scheduled(fixedDelay = INTERVALLE_MS, initialDelay = DELAI_INITIAL_MS)
    public void synchroniser() {
        try {
            synchronisation.synchroniser();
        } catch (RuntimeException e) {
            log.warn("Partenaire principal : passage planifié en échec ({})", e.getClass().getSimpleName());
        }
    }
}
