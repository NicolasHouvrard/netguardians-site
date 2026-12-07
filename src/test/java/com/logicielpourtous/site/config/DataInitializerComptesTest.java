package com.logicielpourtous.site.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.RoleRepository;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;
import com.logicielpourtous.site.support.TenantsDeTest;

import jakarta.persistence.EntityManager;

/** Initialisation au demarrage : effet sur l'etat actif des comptes. Transaction annulee. */
@SpringBootTest
@Transactional
class DataInitializerComptesTest {

    @Autowired @Qualifier("initDatabase") private CommandLineRunner initialisation;
    @Autowired private UserRepository users;
    @Autowired private RoleRepository roles;
    @Autowired private TenantRepository tenants;
    @Autowired private EntityManager em;

    private User compte(boolean ssoSeulement) {
        User u = new User();
        u.setEmail("init-" + UUID.randomUUID() + "@exemple.org");
        u.setPassword("x");
        u.setSsoSeulement(ssoSeulement);
        u.setTenant(TenantsDeTest.premier(tenants));
        // Role de type ESN : celui que l'initialisation reactivait d'office.
        u.getRoles().add(roles.findByName("ROLE_USER").orElseThrow());
        return u;
    }

    private User relu(User u) {
        em.flush();
        em.clear();
        return users.findById(u.getId()).orElseThrow();
    }

    @Test
    void un_compte_en_attente_d_invitation_reste_inactif_et_en_attente() throws Exception {
        User u = compte(true);
        u.creeEnAttenteInvitation();
        u = users.saveAndFlush(u);

        initialisation.run();

        User apres = relu(u);
        assertThat(apres.isActive()).isFalse();
        assertThat(apres.isInvitationEnAttente()).isTrue();
        assertThat(apres.getEmailVerifiedAt()).isNull();
    }

    // La colonne users.active est NOT NULL DEFAULT true : seul le cas « false » existe en base.

    @Test
    void un_compte_esn_desactive_reste_inactif() throws Exception {
        User u = compte(false);
        u.setEmailVerificationToken("jeton-" + UUID.randomUUID());
        u.setActive(false);
        u = users.saveAndFlush(u);

        initialisation.run();

        assertThat(relu(u).isActive()).isFalse();
    }

    @Test
    void un_compte_sans_jeton_de_verification_desactive_reste_inactif() throws Exception {
        User u = compte(false);
        u.getRoles().clear();
        u.setEmailVerificationToken(null);
        u.setActive(false);
        u = users.saveAndFlush(u);

        initialisation.run();

        assertThat(relu(u).isActive()).isFalse();
    }
}
