package com.logicielpourtous.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.Executor;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.task.TaskExecutionAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.scheduling.config.ScheduledTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;

/**
 * Contexte Spring complet de l'Agent avec {@code @EnableScheduling} : l'executor
 * {@code applicationTaskExecutor} (utilise par {@link ReveilController}) existe toujours, et la
 * tache de {@link VerificationPeriodique} est bien enregistree.
 *
 * <p>Aucun cycle ne part pendant le test : delai initial d'une heure, URL du Maitre injoignable,
 * aucun fichier de cle (donc aucun appel au Maitre ni a Docker de toute facon). Le fichier upstream
 * Nginx pointe vers un chemin inexistant sous {@code target/} : seul son chemin est lu au demarrage.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "app.agent.convergence.delai-initial-ms=3600000",
        "app.maitre.url=http://localhost:1",
        "app.nginx.fichier-config-upstream=target/agent-contexte-test/upstream-inexistant.conf"})
class AgentContexteTest {

    @Autowired
    private ApplicationContext contexte;

    @Test
    void contexteDemarre_avecExecutorEtTachePlanifiee() {
        assertThat(contexte.containsBean(TaskExecutionAutoConfiguration.APPLICATION_TASK_EXECUTOR_BEAN_NAME))
                .isTrue();
        assertThat(contexte.getBean(TaskExecutionAutoConfiguration.APPLICATION_TASK_EXECUTOR_BEAN_NAME))
                .isInstanceOf(Executor.class);

        List<ScheduledTask> taches = contexte.getBeansOfType(ScheduledTaskHolder.class).values().stream()
                .flatMap(detenteur -> detenteur.getScheduledTasks().stream())
                .toList();
        // Spring enveloppe la methode planifiee (OutcomeTrackingRunnable) ; son libelle reprend
        // celui de ScheduledMethodRunnable : "<classe>.<methode>".
        assertThat(taches).anySatisfy(tache -> assertThat(tache.getTask().getRunnable().toString())
                .isEqualTo(VerificationPeriodique.class.getName() + ".verifier"));
        assertThat(contexte.getBeansOfType(VerificationPeriodique.class)).hasSize(1);
    }
}
