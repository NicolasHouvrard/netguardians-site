package com.logicielpourtous.site.features.plateforme;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/**
 * Le module {@code plateforme} ne peut dépendre que de {@code commun}. Le compilateur inline les constantes, si bien
 * que ModularityTests ne voit pas un import de constante : on vérifie donc le source de l'accueil directement.
 */
class FrontiereModulesAccueilTest {

	@Test
	void accueilController_neReferencePasLeModuleAuth() throws Exception {
		Path source = Path.of("src/main/java/com/logicielpourtous/site/features/plateforme/AccueilController.java");
		assertThat(Files.readString(source)).doesNotContain("features.auth");
	}

}
