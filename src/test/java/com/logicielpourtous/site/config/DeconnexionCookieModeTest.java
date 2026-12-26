package com.logicielpourtous.site.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;

import jakarta.servlet.http.Cookie;

/** La deconnexion efface le cookie du mode d'affichage (le choix suit le compte, pas le navigateur partage). */
@SpringBootTest
@AutoConfigureMockMvc
class DeconnexionCookieModeTest {

    @Autowired private MockMvc mockMvc;

    @Test
    void logout_effaceLeCookieModeAffichage() throws Exception {
        List<String> entetes = mockMvc.perform(post("/logout").with(csrf()).cookie(new Cookie("mode-affichage", "sombre")))
                .andReturn().getResponse().getHeaders(HttpHeaders.SET_COOKIE);
        assertThat(entetes).anySatisfy(e -> assertThat(e).startsWith("mode-affichage=;").containsIgnoringCase("Max-Age=0").containsIgnoringCase("Path=/"));
    }
}
