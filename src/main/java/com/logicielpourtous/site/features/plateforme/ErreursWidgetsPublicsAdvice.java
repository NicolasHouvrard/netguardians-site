package com.logicielpourtous.site.features.plateforme;

import com.logicielpourtous.site.sdk.WidgetPublic;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Toute exception d'un contrôleur {@link WidgetPublic} (passerelle {@code /pub/<plugin>}, ouverte sans connexion) devient
 * un 503 au corps fixe : jamais de message, de trace ni de nom de classe du plugin vers un anonyme. Le détail reste dans
 * le journal du serveur. Le conseil ne s'applique qu'aux contrôleurs annotés {@link WidgetPublic} : les pages et API
 * des plugins gardent leur traitement d'erreur habituel.
 */
@RestControllerAdvice(annotations = WidgetPublic.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
@ConditionalOnProperty(name = "app.plateforme.actif", havingValue = "true")
public class ErreursWidgetsPublicsAdvice {

	private static final Logger log = LoggerFactory.getLogger(ErreursWidgetsPublicsAdvice.class);

	@ExceptionHandler(Exception.class)
	public ResponseEntity<String> erreur(Exception e) {
		log.warn("Widget public : erreur du plugin", e);
		return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
			.header("Cache-Control", "no-store")
			.header("Retry-After", "2")
			.contentType(MediaType.APPLICATION_JSON)
			.body("{\"erreur\":\"service indisponible\"}");
	}

}
