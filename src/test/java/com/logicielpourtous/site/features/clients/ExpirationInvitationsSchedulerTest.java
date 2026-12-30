package com.logicielpourtous.site.features.clients;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.support.TenantsDeTest;

/** Expiration des invitations de membres : balayage horaire sur le Maitre seulement. Vraie base, transaction annulee. */
@SpringBootTest
@Transactional
class ExpirationInvitationsSchedulerTest {

    @Autowired private ExpirationInvitationsScheduler planificateur;
    @Autowired private InvitationSocieteRepository invitations;
    @Autowired private TenantRepository tenants;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void lePlanificateurExpireLesInvitationsEchuesEtVideLEmpreinte() {
        Tenant tenant = TenantsDeTest.nouveau(tenants);
        Long societe = jdbc.queryForObject("INSERT INTO societes_identites (tva, type, proprietaire_tenant_id) "
                + "VALUES (?, 'CLIENT', ?) RETURNING id", Long.class,
                "T" + UUID.randomUUID().toString().replace("-", "").substring(0, 15), tenant.getId());
        Instant maintenant = Instant.now();
        InvitationSociete echue = invitation(societe, tenant, InvitationSociete.Etat.EN_ATTENTE,
                maintenant.minus(Duration.ofMinutes(5)));
        InvitationSociete valable = invitation(societe, tenant, InvitationSociete.Etat.EN_ATTENTE,
                maintenant.plus(Duration.ofDays(6)));
        InvitationSociete acceptee = invitation(societe, tenant, InvitationSociete.Etat.ACCEPTEE,
                maintenant.minus(Duration.ofDays(1)));

        assertThat(planificateur.expirerAvant(maintenant)).isGreaterThanOrEqualTo(1);

        InvitationSociete apres = invitations.findById(echue.getId()).orElseThrow();
        assertThat(apres.getEtat()).isEqualTo(InvitationSociete.Etat.EXPIREE);
        assertThat(apres.getJetonHash()).isNull();
        assertThat(invitations.findById(valable.getId()).orElseThrow().getEtat()).isEqualTo(InvitationSociete.Etat.EN_ATTENTE);
        assertThat(invitations.findById(valable.getId()).orElseThrow().getJetonHash()).isNotNull();
        assertThat(invitations.findById(acceptee.getId()).orElseThrow().getEtat()).isEqualTo(InvitationSociete.Etat.ACCEPTEE);

        // Idempotent : un second passage ne change plus rien.
        planificateur.expirerAvant(maintenant);
        assertThat(invitations.findById(echue.getId()).orElseThrow().getEtat()).isEqualTo(InvitationSociete.Etat.EXPIREE);
    }

    @Test
    void lePlanificateurEstPlanifieEtAbsentHorsDuMaitre() throws Exception {
        assertThat(ExpirationInvitationsScheduler.class.getMethod("expirer").isAnnotationPresent(Scheduled.class)).isTrue();
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withBean(InvitationSocieteRepository.class, () -> mock(InvitationSocieteRepository.class))
                .withUserConfiguration(ExpirationInvitationsScheduler.class);
        runner.withPropertyValues("app.role=CLIENT")
                .run(c -> assertThat(c).doesNotHaveBean(ExpirationInvitationsScheduler.class));
        runner.withPropertyValues("app.role=partner")
                .run(c -> assertThat(c).doesNotHaveBean(ExpirationInvitationsScheduler.class));
        runner.withPropertyValues("app.role=MASTER")
                .run(c -> assertThat(c).hasSingleBean(ExpirationInvitationsScheduler.class));
        assertThat(ExpirationInvitationsScheduler.class.getMethod("expirer").getAnnotation(Scheduled.class).fixedDelay())
                .isEqualTo(Duration.ofHours(1).toMillis());
        InvitationSocieteRepository enPanne = mock(InvitationSocieteRepository.class);
        when(enPanne.expirerAvant(any(), any(), any())).thenThrow(new IllegalStateException("base"));
        assertThatCode(() -> new ExpirationInvitationsScheduler(enPanne).expirer()).doesNotThrowAnyException();
    }

    private InvitationSociete invitation(Long societe, Tenant tenant, InvitationSociete.Etat etat, Instant expireA) {
        InvitationSociete i = new InvitationSociete();
        i.setSocieteId(societe);
        i.setTenantId(tenant.getId());
        i.setEmail("exp-" + UUID.randomUUID() + "@exemple.test");
        i.setRole("ROLE_CLIENT");
        i.setJetonHash(etat == InvitationSociete.Etat.EN_ATTENTE ? "h" + UUID.randomUUID() : null);
        i.setEtat(etat);
        i.setCreeA(Instant.now().minus(Duration.ofDays(8)));
        i.setExpireA(expireA);
        return invitations.saveAndFlush(i);
    }
}
