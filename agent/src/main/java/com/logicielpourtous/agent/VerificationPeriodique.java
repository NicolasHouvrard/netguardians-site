package com.logicielpourtous.agent;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Verification periodique de la version (convergence vers la version du Maitre) : 2 min apres le
 * demarrage puis toutes les 10 min par defaut, demande un cycle a {@link ReveilController}.
 *
 * <p>Ne pilote JAMAIS l'orchestrateur directement : passer par
 * {@link ReveilController#demanderCycle()} garantit le meme verrou et la meme relance coalescee que
 * {@code POST /reveil}, donc au plus un cycle (et une bascule) a la fois. Un cycle peut durer plus
 * que l'intervalle (fenetre de sante de 10 min sur NAS) : une demande arrivee pendant ce temps
 * produit exactement un cycle de plus, jamais un cycle parallele.
 *
 * <p>{@code app.agent.convergence.active=false} : la methode planifiee ne fait rien, et
 * {@link OrchestrateurDeploiement} ne demande jamais la version cible (comportement d'avant).
 */
@Component
public class VerificationPeriodique {

    private static final Logger log = LoggerFactory.getLogger(VerificationPeriodique.class);

    private final ReveilController reveil;
    private final boolean active;
    private final long intervalleMs;
    private final long delaiInitialMs;

    public VerificationPeriodique(ReveilController reveil,
                                  @Value("${app.agent.convergence.active:true}") boolean active,
                                  @Value("${app.agent.convergence.intervalle-ms:600000}") long intervalleMs,
                                  @Value("${app.agent.convergence.delai-initial-ms:120000}") long delaiInitialMs) {
        this.reveil = reveil;
        this.active = active;
        this.intervalleMs = intervalleMs;
        this.delaiInitialMs = delaiInitialMs;
    }

    @Scheduled(initialDelayString = "${app.agent.convergence.delai-initial-ms:120000}",
               fixedDelayString = "${app.agent.convergence.intervalle-ms:600000}")
    void verifier() {
        if (active) {
            reveil.demanderCycle();
        }
    }

    /** Ligne INFO reperee au demarrage : permet de verifier qu'on execute bien le nouvel Agent. */
    @EventListener(ApplicationReadyEvent.class)
    void annoncerAuDemarrage() {
        if (active) {
            log.info("Agent : suivi de la version du Maitre actif, toutes les {} (premier controle dans {})",
                    duree(intervalleMs), duree(delaiInitialMs));
        } else {
            log.info("Agent : suivi de la version du Maitre desactive (app.agent.convergence.active=false), "
                    + "seuls les ordres de deploiement font foi");
        }
    }

    private static String duree(long ms) {
        if (ms > 0 && ms % 60_000 == 0) {
            return (ms / 60_000) + " min";
        }
        if (ms % 1000 == 0) {
            return (ms / 1000) + " s";
        }
        return ms + " ms";
    }
}
