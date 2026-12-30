package com.logicielpourtous.site.support;

import org.springframework.context.ApplicationContext;
import org.springframework.core.Ordered;
import org.springframework.test.context.TestContext;
import org.springframework.test.context.TestExecutionListener;

/**
 * Garde le contexte Spring du test en cours, pour les aides statiques de test (comptes enregistres en base). Declare
 * dans {@code META-INF/spring.factories} : actif pour tous les tests, sans effet sur la production.
 */
public class ContexteDeTestCourant implements TestExecutionListener, Ordered {

    private static volatile ApplicationContext courant;

    static ApplicationContext contexte() {
        ApplicationContext c = courant;
        if (c == null) {
            throw new IllegalStateException("Aucun contexte de test en cours.");
        }
        return c;
    }

    @Override
    public void beforeTestMethod(TestContext testContext) {
        if (testContext.hasApplicationContext()) {
            courant = testContext.getApplicationContext();
        }
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
