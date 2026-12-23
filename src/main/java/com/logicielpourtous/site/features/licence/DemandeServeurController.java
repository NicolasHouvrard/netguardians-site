package com.logicielpourtous.site.features.licence;

import java.io.IOException;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Conditional;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.logicielpourtous.site.features.commun.SurMaitre;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Sur le Maitre : {@code POST /api/licence/demandes-serveur}, signal d'un partenaire principal qui souhaite un nouveau
 * serveur. Le serveur appelant est resolu depuis le principal ({@code Long}) pose par {@link LicenceApiKeyAuthFilter},
 * jamais depuis le corps (un champ inconnu fait refuser la requete). Serveur inactif ou non PARTNER = 403 ; plafond de
 * demandes ouvertes atteint = 429 ; corps invalide = 400 ; aucune reponse ne porte de detail.
 */
@RestController
@RequestMapping("/api/licence/demandes-serveur")
@Conditional(SurMaitre.class)
public class DemandeServeurController {

    private static final Logger log = LoggerFactory.getLogger(DemandeServeurController.class);

    static final int CORPS_MAX_OCTETS = 16384;
    private static final Set<String> CHAMPS = Set.of("siren", "raisonSociale", "email", "motif");
    private static final String RETRY_APRES_SECONDES = "30";

    /** Lecture stricte : doublons de cle et suite apres le premier objet refuses. */
    private static final ObjectMapper LECTEUR = new ObjectMapper()
            .configure(JsonParser.Feature.STRICT_DUPLICATE_DETECTION, true)
            .configure(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, true);

    private final DemandeServeurService service;

    public DemandeServeurController(DemandeServeurService service) {
        this.service = service;
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> deposer(HttpServletRequest requete) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        Object principal = authentication == null ? null : authentication.getPrincipal();
        if (!(principal instanceof Long serveurId)) {
            log.warn("Appel licence refuse : principal inattendu");
            return reponse(HttpStatus.FORBIDDEN, Map.of("erreur", "interdit"));
        }
        if (!jsonDeclare(requete)) {
            return reponse(HttpStatus.UNSUPPORTED_MEDIA_TYPE, Map.of("erreur", "type non supporte"));
        }
        DemandeServeurValidation.Demande demande = lire(requete);
        if (demande == null) {
            return reponse(HttpStatus.BAD_REQUEST, Map.of("erreur", "requete invalide"));
        }
        try {
            return switch (service.enregistrer(serveurId, demande)) {
                case ENREGISTREE -> reponse(HttpStatus.OK, Map.of("statut", DemandeServeur.RECUE));
                case INTERDIT -> {
                    log.warn("Demande de serveur refusee : l'appelant {} n'est pas un serveur partenaire actif", serveurId);
                    yield reponse(HttpStatus.FORBIDDEN, Map.of("erreur", "interdit"));
                }
                case LIMITE_ATTEINTE -> reponse(HttpStatus.TOO_MANY_REQUESTS, Map.of("erreur", "limite atteinte"));
            };
        } catch (RuntimeException e) {
            log.warn("Demande de serveur indisponible ({})", e.getClass().getSimpleName());
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .header(HttpHeaders.RETRY_AFTER, RETRY_APRES_SECONDES)
                    .cacheControl(CacheControl.noStore())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("erreur", "indisponible"));
        }
    }

    private static boolean jsonDeclare(HttpServletRequest requete) {
        String type = requete.getContentType();
        if (type == null) {
            return false;
        }
        try {
            return MediaType.APPLICATION_JSON.includes(MediaType.parseMediaType(type));
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Corps JSON strict et borne ; {@code null} pour tout ecart (inconnu, type, taille, doublon, suite, regle de forme). */
    private static DemandeServeurValidation.Demande lire(HttpServletRequest requete) {
        try {
            if (requete.getContentLengthLong() > CORPS_MAX_OCTETS) {
                return null;
            }
            byte[] octets = requete.getInputStream().readNBytes(CORPS_MAX_OCTETS + 1);
            if (octets.length == 0 || octets.length > CORPS_MAX_OCTETS) {
                return null;
            }
            JsonNode corps = LECTEUR.readTree(octets);
            if (corps == null || !corps.isObject()) {
                return null;
            }
            for (var noms = corps.fieldNames(); noms.hasNext();) {
                if (!CHAMPS.contains(noms.next())) {
                    return null;
                }
            }
            return DemandeServeurValidation.valider(texte(corps, "siren"), texte(corps, "raisonSociale"),
                    texte(corps, "email"), texte(corps, "motif"));
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** Valeur du champ s'il est bien une chaine, sinon {@code null} (absent, nul ou d'un autre type). */
    private static String texte(JsonNode corps, String champ) {
        JsonNode n = corps.get(champ);
        return n != null && n.isTextual() ? n.textValue() : null;
    }

    private static ResponseEntity<Map<String, Object>> reponse(HttpStatus statut, Map<String, Object> corps) {
        return ResponseEntity.status(statut)
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_JSON)
                .body(corps);
    }
}
