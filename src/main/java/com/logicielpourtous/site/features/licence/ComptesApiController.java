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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.logicielpourtous.site.features.commun.DemandeCreation;
import com.logicielpourtous.site.features.commun.ResultatCreation;
import com.logicielpourtous.site.features.commun.SurMaitre;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Sur le Maitre : un serveur enrole demande la creation d'un compte ({@code POST /api/licence/comptes}) et relit
 * l'etat de son rattachement ({@code GET /api/licence/comptes/{id}}). Le serveur appelant est resolu depuis le
 * principal ({@code Long}) pose par {@link LicenceApiKeyAuthFilter}, jamais depuis la requete.
 * <p>
 * Aucune reponse ne porte de detail : corps invalide = 400, refus = 200 {@code REFUSEE} quelle qu'en soit la cause,
 * toute erreur du service (annuaire, envoi, base, imprevu) = 503 avec {@code Retry-After}, rattachement inconnu ou
 * d'un autre serveur = le meme 404.
 */
@RestController
@RequestMapping("/api/licence/comptes")
@Conditional(SurMaitre.class)
public class ComptesApiController {

    private static final Logger log = LoggerFactory.getLogger(ComptesApiController.class);

    static final int CORPS_MAX_OCTETS = 4096;
    static final int EMAIL_MAX = 254;
    static final int NOM_MAX = 200;
    static final int ROLE_MAX = 50;
    static final int NOM_SOCIETE_MAX = 200;
    private static final String RETRY_APRES_SECONDES = "30";
    /** La limite d'adresses est horaire : inutile de rejouer avant quelques minutes. */
    private static final String RETRY_APRES_LIMITE_SECONDES = "600";
    private static final Set<String> CHAMPS = Set.of("email", "nom", "societeId", "role", "nomSociete");

    /** Lecture stricte : doublons de cle et suite apres le premier objet refuses. */
    private static final ObjectMapper LECTEUR = new ObjectMapper()
            .configure(JsonParser.Feature.STRICT_DUPLICATE_DETECTION, true)
            .configure(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, true);

    private final CreationCompteService service;
    private final LicenceServeurRepository serveurs;
    private final RattachementCompteRepository rattachements;

    public ComptesApiController(CreationCompteService service, LicenceServeurRepository serveurs,
                                RattachementCompteRepository rattachements) {
        this.service = service;
        this.serveurs = serveurs;
        this.rattachements = rattachements;
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> creer(HttpServletRequest requete) {
        Appelant appelant = appelant();
        if (appelant.echec() != null) {
            return appelant.echec();
        }
        Long serveurId = appelant.serveurId();
        if (!jsonDeclare(requete)) {
            return reponse(HttpStatus.UNSUPPORTED_MEDIA_TYPE, Map.of("erreur", "type non supporte"));
        }
        DemandeCreation demande = lire(requete);
        if (demande == null) {
            return reponse(HttpStatus.BAD_REQUEST, Map.of("erreur", "requete invalide"));
        }
        try {
            ResultatCreation resultat = service.demanderCreation(serveurId, demande);
            if (resultat == null || resultat.statut() == ResultatCreation.Statut.REFUSEE) {
                return reponse(HttpStatus.OK, Map.of("statut", ResultatCreation.Statut.REFUSEE.name()));
            }
            return reponse(HttpStatus.OK, resultat.rattachementId() == null
                    ? Map.of("statut", resultat.statut().name())
                    : Map.of("statut", resultat.statut().name(), "rattachementId", resultat.rattachementId()));
        } catch (CreationCompteLimiteAtteinteException e) {
            // Volume du serveur appelant : a rejouer plus tard, sans aucun renseignement sur l'adresse.
            log.warn("Creation de compte : limite horaire atteinte pour le serveur {}", serveurId);
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header(HttpHeaders.RETRY_AFTER, RETRY_APRES_LIMITE_SECONDES)
                    .cacheControl(CacheControl.noStore())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("erreur", "limite atteinte"));
        } catch (RuntimeException e) {
            // Annuaire, envoi, base ou imprevu : jamais de detail vers le serveur appelant.
            log.warn("Creation de compte indisponible ({})", e.getClass().getSimpleName());
            return indisponible();
        }
    }

    /** L'identifiant est lu en texte : non numerique ou hors limites = le meme 404 qu'un identifiant inconnu. */
    @GetMapping("/{rattachementId}")
    public ResponseEntity<Map<String, Object>> statut(@PathVariable String rattachementId) {
        Appelant appelant = appelant();
        if (appelant.echec() != null) {
            return appelant.echec();
        }
        Long serveurId = appelant.serveurId();
        Long id = identifiant(rattachementId);
        if (id == null) {
            return introuvable();
        }
        try {
            return rattachements.findById(id)
                    .filter(r -> serveurId.equals(r.getLicenceServeurId()))
                    .map(r -> reponse(HttpStatus.OK, Map.<String, Object>of("statut", r.getEtat().name())))
                    .orElseGet(ComptesApiController::introuvable);
        } catch (RuntimeException e) {
            log.warn("Lecture de rattachement indisponible ({})", e.getClass().getSimpleName());
            return indisponible();
        }
    }

    /** Serveur appelant verifie, ou la reponse d'echec toute prete (403 : pas un serveur actif ; 503 : non verifiable). */
    private record Appelant(Long serveurId, ResponseEntity<Map<String, Object>> echec) {
    }

    private Appelant appelant() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        Object principal = authentication == null ? null : authentication.getPrincipal();
        if (!(principal instanceof Long serveurId)) {
            log.warn("Appel licence refuse : principal inattendu");
            return new Appelant(null, interdit());
        }
        try {
            LicenceServeur serveur = serveurs.findById(serveurId).orElse(null);
            if (serveur == null || serveur.getStatut() != LicenceServeur.LicenceServeurStatut.ACTIF) {
                log.warn("Appel licence refuse : appelant {} n'est pas un serveur actif", serveurId);
                return new Appelant(null, interdit());
            }
        } catch (RuntimeException e) {
            // Pas « revoque » : le client doit reessayer, pas renoncer.
            log.warn("Appelant licence non verifiable ({})", e.getClass().getSimpleName());
            return new Appelant(null, indisponible());
        }
        return new Appelant(serveurId, null);
    }

    /** Vrai si le Content-Type declare est compatible avec {@code application/json} (parametres comme charset admis). */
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

    /** Entier positif en chiffres seulement, sinon {@code null}. */
    private static Long identifiant(String brut) {
        if (brut == null || brut.isEmpty() || brut.length() > 18 || !brut.chars().allMatch(c -> c >= '0' && c <= '9')) {
            return null;
        }
        return Long.valueOf(brut);
    }

    /** Corps JSON strict et borne ; {@code null} pour tout ecart (inconnu, type, taille, doublon, suite). */
    private static DemandeCreation lire(HttpServletRequest requete) {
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
            String email = texte(corps, "email", EMAIL_MAX, true);
            String nom = texte(corps, "nom", NOM_MAX, false);
            String role = texte(corps, "role", ROLE_MAX, true);
            String nomSociete = texte(corps, "nomSociete", NOM_SOCIETE_MAX, false);
            JsonNode societe = corps.get("societeId");
            if (email == null || role == null || societe == null || !societe.isIntegralNumber()
                    || !societe.canConvertToLong() || societe.asLong() <= 0
                    || (corps.has("nom") && !corps.get("nom").isNull() && nom == null)
                    || (corps.has("nomSociete") && !corps.get("nomSociete").isNull()
                            && (nomSociete == null || contientControle(nomSociete)))) {
                return null;
            }
            return new DemandeCreation(email, nom, societe.asLong(), role, nomSociete);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /**
     * Vrai si le texte contient un caractere de controle (retour a la ligne compris), un caractere de format (sens
     * d'ecriture, largeur nulle...) ou un separateur de ligne ou de paragraphe.
     */
    static boolean contientControle(String texte) {
        return texte.codePoints().anyMatch(c -> Character.isISOControl(c)
                || Character.getType(c) == Character.FORMAT
                || Character.getType(c) == Character.LINE_SEPARATOR
                || Character.getType(c) == Character.PARAGRAPH_SEPARATOR);
    }

    /** Valeur texte du champ si c'est bien une chaine de longueur admise, sinon {@code null} (absent compris). */
    private static String texte(JsonNode corps, String champ, int max, boolean obligatoire) {
        JsonNode n = corps.get(champ);
        if (n == null || n.isNull()) {
            return null;
        }
        if (!n.isTextual() || n.textValue().length() > max || (obligatoire && n.textValue().isBlank())) {
            return null;
        }
        return n.textValue();
    }

    private static ResponseEntity<Map<String, Object>> interdit() {
        return reponse(HttpStatus.FORBIDDEN, Map.of("erreur", "interdit"));
    }

    private static ResponseEntity<Map<String, Object>> introuvable() {
        return reponse(HttpStatus.NOT_FOUND, Map.of("erreur", "introuvable"));
    }

    private static ResponseEntity<Map<String, Object>> indisponible() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, RETRY_APRES_SECONDES)
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("erreur", "indisponible"));
    }

    private static ResponseEntity<Map<String, Object>> reponse(HttpStatus statut, Map<String, Object> corps) {
        return ResponseEntity.status(statut)
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_JSON)
                .body(corps);
    }
}
