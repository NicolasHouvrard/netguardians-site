package com.logicielpourtous.site.features.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.HashSet;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.customers.CustomerRepository;
import com.logicielpourtous.site.features.identite.SocieteIdentiteRepository;
import com.logicielpourtous.site.features.plateforme.ControleCapacites;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.user.Appartenance;
import com.logicielpourtous.site.features.user.User;

/**
 * Controle propre du selecteur de societe, appele DIRECTEMENT (sans la chaine de securite, dont la revalidation des
 * appartenances ferme d'abord toute session perimee) : il refuse seul un choix dont le compte recharge est perime.
 */
class ChoixSocieteControleurDirectTest {

    private final CustomUserDetailsService chargeur = mock(CustomUserDetailsService.class);
    private final CustomTenantSuccessHandler succes = mock(CustomTenantSuccessHandler.class);
    private final ChoixSocieteController controleur = new ChoixSocieteController(mock(CustomerRepository.class),
            mock(ControleCapacites.class), mock(SocieteIdentiteRepository.class), chargeur, succes);

    private User personne() {
        User u = new User();
        ReflectionTestUtils.setField(u, "id", 77L);
        u.setEmail("direct@exemple.org");
        u.setPassword("x");
        u.setActive(true);
        u.setRoles(new HashSet<>(java.util.Set.of(new Role("ROLE_CLIENT", "c", "CLIENT"))));
        Tenant t = new Tenant();
        ReflectionTestUtils.setField(t, "id", 5L);
        t.setSchemaName("direct");
        u.setTenant(t);
        return u;
    }

    private Appartenance appartenance(long id, User u) {
        Appartenance a = new Appartenance();
        ReflectionTestUtils.setField(a, "id", id);
        a.setUserId(u.getId());
        a.setTenant(u.getTenant());
        a.setRoles(new HashSet<>(u.getRoles()));
        return a;
    }

    private UsernamePasswordAuthenticationToken session(User u, Appartenance... as) {
        CustomUserDetails compte = new CustomUserDetails(u, List.of(as), null);
        return new UsernamePasswordAuthenticationToken(compte, null, compte.getAuthorities());
    }

    private void refuse(UsernamePasswordAuthenticationToken auth, Long choix) {
        assertThatThrownBy(() -> controleur.choisir(choix, auth, new MockHttpServletRequest(),
                new MockHttpServletResponse()))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        verifyNoInteractions(succes);
    }

    @Test
    void uneAppartenanceSupprimeeDepuisLaConnexionEstRefuseeParLeControleur() {
        User u = personne();
        Appartenance a1 = appartenance(1L, u);
        Appartenance a2 = appartenance(2L, u);
        // Rechargement : la seconde appartenance n'existe plus, l'identifiant choisi n'est donc plus actif.
        when(chargeur.charger(eq("direct@exemple.org"), eq(2L)))
                .thenReturn(new CustomUserDetails(u, List.of(a1), null));
        refuse(session(u, a1, a2), 2L);
    }

    @Test
    void unCompteIntrouvableOuDesactiveEstRefuseParLeControleur() {
        User u = personne();
        Appartenance a1 = appartenance(1L, u);
        Appartenance a2 = appartenance(2L, u);
        when(chargeur.charger(any(), eq(1L))).thenThrow(new UsernameNotFoundException("absent"));
        refuse(session(u, a1, a2), 1L);

        User inactif = personne();
        inactif.setActive(false);
        when(chargeur.charger(any(), eq(2L))).thenReturn(new CustomUserDetails(inactif, List.of(a1, a2), 2L));
        refuse(session(u, a1, a2), 2L);
    }

    @Test
    void unIdentifiantQuiNEstPasCeluiDuCompteEstRefuseParLeControleur() {
        User u = personne();
        refuse(session(u, appartenance(1L, u), appartenance(2L, u)), 999L);
    }
}
