package com.logicielpourtous.site.features.intra;

import com.logicielpourtous.site.support.ComptesDeTest;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;

import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.user.User;

/**
 * Les anciens tableaux de bord de l'intranet et de l'espace client n'existent plus : leurs adresses renvoient vers
 * l'accueil à tuiles {@code /accueil}.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AccueilRedirectionsTest {

	@Autowired
	private MockMvc mvc;

	@Autowired
	private TenantRepository tenantRepository;

	@Test
	void l_accueil_de_l_intranet_renvoie_vers_l_accueil_a_tuiles() throws Exception {
		mvc.perform(get("/intra").with(user(compte("TECHNICIEN", "ESN")))).andExpect(redirectedUrl("/accueil"));
	}

	@Test
	void un_ancien_tableau_de_bord_de_l_intranet_renvoie_vers_l_accueil_a_tuiles() throws Exception {
		mvc.perform(get("/intra/dashboard/commercial").with(user(compte("ADMIN", "ESN"))))
				.andExpect(redirectedUrl("/accueil"));
	}

	@Test
	void l_accueil_de_l_espace_client_renvoie_vers_l_accueil_a_tuiles() throws Exception {
		mvc.perform(get("/espace").with(user(compte("CLIENT", "CLIENT")))).andExpect(redirectedUrl("/accueil"));
	}

	private CustomUserDetails compte(String role, String type) {
		Tenant tenant = new Tenant();
		tenant.setName("Tenant redirections");
		tenant.setSchemaName("test_tenant_" + UUID.randomUUID());
		tenant = tenantRepository.save(tenant);

		User user = new User();
		user.setEmail("redirections-" + UUID.randomUUID() + "@logicielpourtous.com");
		user.setPassword("test");
		user.setFullName("Test " + role);
		user.setActive(true);
		user.setTenant(tenant);
		user.setRoles(Set.of(new Role(role, role, type)));
		return ComptesDeTest.persister(new CustomUserDetails(user));
	}

}
