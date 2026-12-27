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
 * <p>
 * Seules les EXCEPTIONS sont converties : une réponse 5xx que le plugin renvoie lui-même, sans exception, est transmise
 * telle quelle (son corps est de la responsabilité du plugin).
 */
@RestControllerAdvice(annotations = WidgetPublic.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
@ConditionalOnProperty(name = "app.plateforme.actif", havingValue = "true")
public class ErreursWidgetsPublicsAdvice {

	private static final Logger log = LoggerFactory.getLogger(ErreursWidgetsPublicsAdvice.class);

	/** Erreurs de liaison ou de lecture de la requête : causées par l'appelant, pas par un défaut du plugin. */
	private static boolean causeParLeClient(Exception e) {
		return e instanceof org.springframework.web.bind.ServletRequestBindingException
				|| e instanceof org.springframework.beans.TypeMismatchException
				|| e instanceof org.springframework.http.converter.HttpMessageNotReadableException
				|| e instanceof org.springframework.web.bind.MethodArgumentNotValidException
				|| e instanceof org.springframework.web.method.annotation.MethodArgumentTypeMismatchException
				|| e instanceof org.springframework.web.bind.MissingServletRequestParameterException
				|| e instanceof org.springframework.web.HttpMediaTypeException
				|| e instanceof org.springframework.web.HttpRequestMethodNotSupportedException;
	}

	@ExceptionHandler(Exception.class)
	public ResponseEntity<String> erreur(Exception e) {
		if (causeParLeClient(e)) {
			log.debug("Widget public : requête invalide ({})", e.getClass().getSimpleName());
		}
		else {
			log.warn("Widget public : erreur du plugin", e);
		}
		return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
			.header("Cache-Control", "no-store")
			.header("Retry-After", "2")
			.contentType(MediaType.APPLICATION_JSON)
			.body("{\"erreur\":\"service indisponible\"}");
	}

}
