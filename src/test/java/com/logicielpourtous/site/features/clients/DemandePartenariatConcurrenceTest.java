package com.logicielpourtous.site.features.clients;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.logicielpourtous.site.features.identite.EmailsUtilises;
import com.logicielpourtous.site.features.identite.NumerosSociete;

/** Deux saisies simultanées du même SIREN : une seule réussit, l'autre reçoit un refus métier propre. Sans transaction de test. */
@SpringBootTest
class DemandePartenariatConcurrenceTest {

    @Autowired private DemandePartenariatService service;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private EmailsUtilises emailsUtilises;

    private String siren;

    @AfterEach
    void nettoyer() {
        if (siren != null) {
            jdbc.update("DELETE FROM demandes_partenariat WHERE siren = ?", siren);
        }
    }

    @Test
    void deuxSaisiesSimultaneesDuMemeSirenNEnCreentQuUne() throws Exception {
        for (int n = 870000000 + (int) (Math.random() * 100000000);; n++) {
            String s = String.valueOf(n);
            if (NumerosSociete.sirenValide(s)
                    && jdbc.queryForObject("SELECT count(*) FROM societes_identites WHERE siren = ?", Long.class, s) == 0) {
                siren = s;
                break;
            }
        }
        CountDownLatch depart = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Boolean>> resultats = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                String mail = "conc" + i + "@example.test";
                Callable<Boolean> tache = () -> {
                    depart.await();
                    try {
                        service.saisirParPrincipal(siren, "Société concurrente", mail, "Contact");
                        return true;
                    }
                    catch (IllegalStateException e) {
                        assertThat(e.getMessage()).contains("déjà en attente");
                        return false;
                    }
                };
                resultats.add(pool.submit(tache));
            }
            depart.countDown();
            int reussites = 0;
            for (Future<Boolean> f : resultats) {
                if (f.get()) {
                    reussites++;
                }
            }
            assertThat(reussites).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM demandes_partenariat WHERE siren = ?", Long.class,
                    siren)).isEqualTo(1);
        }
        finally {
            pool.shutdownNow();
        }
    }
}
