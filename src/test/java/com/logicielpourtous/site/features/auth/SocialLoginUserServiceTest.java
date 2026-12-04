package com.logicielpourtous.site.features.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.security.oauth2.core.user.OAuth2User;

import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;

/** Connexion sociale hors OpenID Connect : rattachement a un compte local existant. */
class SocialLoginUserServiceTest {

    private final UserRepository repo = mock(UserRepository.class);
    private final SocialLoginUserService service = new SocialLoginUserService(repo);

    private static OAuth2User identite(String email) {
        return new DefaultOAuth2User(List.of(), Map.of("sub", "abc", "email", email), "sub");
    }

    private static User compte(String email, boolean actif, boolean ssoSeulement) {
        User u = new User();
        u.setEmail(email);
        u.setActive(actif);
        u.setSsoSeulement(ssoSeulement);
        return u;
    }

    @Test
    void un_compte_actif_ordinaire_est_rattache() {
        when(repo.findByEmail("alice@example.org")).thenReturn(Optional.of(compte("alice@example.org", true, false)));
        assertThat(service.rattacher(identite("Alice@example.org"), "google").getAttributes())
                .containsEntry("email", "Alice@example.org");
    }

    @Test
    void un_compte_inactif_est_refuse() {
        when(repo.findByEmail("alice@example.org")).thenReturn(Optional.of(compte("alice@example.org", false, false)));
        assertThatThrownBy(() -> service.rattacher(identite("alice@example.org"), "google"))
                .isInstanceOf(OAuth2AuthenticationException.class);
    }

    @Test
    void un_compte_reserve_a_la_connexion_unique_est_refuse() {
        when(repo.findByEmail("alice@example.org")).thenReturn(Optional.of(compte("alice@example.org", true, true)));
        assertThatThrownBy(() -> service.rattacher(identite("alice@example.org"), "google"))
                .isInstanceOf(OAuth2AuthenticationException.class);
    }
}
