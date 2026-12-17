package com.logicielpourtous.site.features.licence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.Scheduled;

class SynchronisationPartenairePrincipalSchedulerTest {

    @Configuration
    @Import(SynchronisationPartenairePrincipalScheduler.class)
    static class Config {
        @Bean
        SynchronisationPartenairePrincipal synchronisation() {
            return mock(SynchronisationPartenairePrincipal.class);
        }
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(Config.class);

    @Test
    void n_existe_pas_sur_le_maitre() {
        runner.withPropertyValues("app.licence.master-url=http://m", "app.role=MASTER")
                .run(c -> assertThat(c).doesNotHaveBean(SynchronisationPartenairePrincipalScheduler.class));
        runner.withPropertyValues("app.licence.master-url=http://m")
                .run(c -> assertThat(c).doesNotHaveBean(SynchronisationPartenairePrincipalScheduler.class));
        runner.withPropertyValues("app.role=CLIENT")
                .run(c -> assertThat(c).doesNotHaveBean(SynchronisationPartenairePrincipalScheduler.class));
    }

    @Test
    void role_invalide_ou_vide_est_traite_comme_maitre_donc_pas_de_bean() {
        runner.withPropertyValues("app.licence.master-url=http://m", "app.role=MASTRE")
                .run(c -> assertThat(c).doesNotHaveBean(SynchronisationPartenairePrincipalScheduler.class));
        runner.withPropertyValues("app.licence.master-url=http://m", "app.role=")
                .run(c -> assertThat(c).doesNotHaveBean(SynchronisationPartenairePrincipalScheduler.class));
        runner.withPropertyValues("app.licence.master-url=http://m", "app.role=o'x")
                .run(c -> assertThat(c).doesNotHaveBean(SynchronisationPartenairePrincipalScheduler.class));
    }

    @Test
    void existe_sur_un_serveur_enrole() {
        runner.withPropertyValues("app.licence.master-url=http://m", "app.role=CLIENT")
                .run(c -> assertThat(c).hasSingleBean(SynchronisationPartenairePrincipalScheduler.class));
        runner.withPropertyValues("app.licence.master-url=http://m", "app.role= client ")
                .run(c -> assertThat(c).hasSingleBean(SynchronisationPartenairePrincipalScheduler.class));
        runner.withPropertyValues("app.licence.master-url=http://m", "app.role=partner")
                .run(c -> assertThat(c).hasSingleBean(SynchronisationPartenairePrincipalScheduler.class));
    }

    @Test
    void une_exception_du_service_n_arrete_pas_la_planification() {
        SynchronisationPartenairePrincipal service = mock(SynchronisationPartenairePrincipal.class);
        doThrow(new IllegalStateException("boom")).when(service).synchroniser();
        assertThatCode(() -> new SynchronisationPartenairePrincipalScheduler(service).synchroniser()).doesNotThrowAnyException();
        verify(service).synchroniser();
    }

    @Test
    void s_execute_au_demarrage_et_periodiquement() throws Exception {
        Scheduled s = SynchronisationPartenairePrincipalScheduler.class.getMethod("synchroniser").getAnnotation(Scheduled.class);
        assertThat(s).isNotNull();
        assertThat(s.fixedDelay()).isEqualTo(SynchronisationPartenairePrincipalScheduler.INTERVALLE_MS);
        assertThat(s.initialDelay()).isBetween(1L, 60_000L);
    }
}
