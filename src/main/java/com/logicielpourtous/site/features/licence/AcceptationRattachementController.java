package com.logicielpourtous.site.features.licence;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Conditional;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import com.logicielpourtous.site.config.CompteUniqueLogoutHandler;
import com.logicielpourtous.site.features.commun.AdressesEmail;
import com.logicielpourtous.site.features.commun.SurMaitre;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

/**
 * Maitre : page ou une personne accepte ou refuse une demande de rattachement a une societe
 * ({@code /compte/acceptation/{jeton}}, lien recu par e-mail).
 * <ul>
 * <li>Connexion exigee (chaine web), ouverte par Authelia (marqueur {@link CompteUniqueLogoutHandler#COMPTE_UNIQUE}),
 * avec l'adresse de l'identite concernee : un lien transfere ou intercepte ne suffit pas.</li>
 * <li>Le jeton du lien n'est jamais stocke : seule son empreinte SHA-256 sert a retrouver la demande. Il ne sert
 * qu'une fois et expire ({@code expireA}) ; la decision est une ecriture conditionnelle unique
 * ({@link RattachementCompteRepository#decider}).</li>
 * <li>Jeton inconnu, mal forme, expire, deja utilise, demande dans un autre etat, autre personne, session sans
 * Authelia : toujours la meme page « demande introuvable » (404), sans aucune donnee propre a la demande.</li>
 * <li>Les POST exigent le jeton CSRF (voir {@code SecurityConfig.csrfCible()}).</li>
 * </ul>
 * N'existe que sur le Maitre.
 */
@Controller
@RequestMapping(AcceptationRattachementController.BASE)
@Conditional(SurMaitre.class)
public class AcceptationRattachementController {

    static final String BASE = "/compte/acceptation";

    private static final Logger log = LoggerFactory.getLogger(AcceptationRattachementController.class);

    private static final String VUE = "licence/acceptation-rattachement";

    /** Forme d'un jeton emis par {@link LicenceCles#generate()} (base64url sans remplissage). */
    private static final Pattern FORME_JETON = Pattern.compile("^[A-Za-z0-9_-]{20,128}$");

    /** Messages apres une decision : liste fermee, indexee par le parametre {@code resultat}. */
    private static final Map<String, String> RESULTATS = Map.of(
            "acceptee", "Demande acceptée. Votre accès sera ouvert à votre prochaine connexion sur le serveur de la société.",
            "refusee", "Demande refusée. Aucun accès n'a été créé.");

    private static final DateTimeFormatter FORMAT_DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
            .withZone(ZoneId.of("Europe/Paris"));

    private final RattachementCompteRepository rattachements;
    private final IdentiteCompteRepository identites;
    private final LicenceServeurRepository serveurs;

    public AcceptationRattachementController(RattachementCompteRepository rattachements,
                                             IdentiteCompteRepository identites, LicenceServeurRepository serveurs) {
        this.rattachements = rattachements;
        this.identites = identites;
        this.serveurs = serveurs;
    }

    /** Page sans jeton : resultat d'une decision, ou rappel d'utiliser le lien recu. */
    @GetMapping
    public String accueil(@RequestParam(name = "resultat", required = false) String resultat, Model model,
                          HttpServletResponse response) {
        entetes(response);
        model.addAttribute("mode", "accueil");
        model.addAttribute("message", resultat == null ? null : RESULTATS.get(resultat));
        return vue(model);
    }

    @GetMapping("/{jeton}")
    public String afficher(@PathVariable String jeton, Authentication auth, HttpServletRequest request,
                           HttpServletResponse response, Model model) {
        entetes(response);
        Optional<RattachementCompte> demande = demandeDe(jeton, auth, request);
        if (demande.isEmpty()) {
            return introuvable(response, model);
        }
        RattachementCompte r = demande.get();
        model.addAttribute("mode", "demande");
        model.addAttribute("jeton", jeton);
        model.addAttribute("societe", serveurs.findById(r.getLicenceServeurId())
                .map(CreationCompteService::libelleSociete).orElse(null));
        model.addAttribute("nomSociete", r.getNomSociete());
        model.addAttribute("role", r.getRole());
        model.addAttribute("expireLe", FORMAT_DATE.format(r.getExpireA()));
        return vue(model);
    }

    @PostMapping("/{jeton}/accepter")
    public String accepter(@PathVariable String jeton, Authentication auth, HttpServletRequest request,
                           HttpServletResponse response, Model model) {
        return decider(jeton, RattachementCompte.Etat.EN_ATTENTE_ACTIVATION, "acceptee", auth, request, response, model);
    }

    @PostMapping("/{jeton}/refuser")
    public String refuser(@PathVariable String jeton, Authentication auth, HttpServletRequest request,
                          HttpServletResponse response, Model model) {
        return decider(jeton, RattachementCompte.Etat.REFUSE, "refusee", auth, request, response, model);
    }

    private String decider(String jeton, RattachementCompte.Etat decision, String resultat, Authentication auth,
                           HttpServletRequest request, HttpServletResponse response, Model model) {
        entetes(response);
        Optional<RattachementCompte> demande = demandeDe(jeton, auth, request);
        if (demande.isEmpty()) {
            return introuvable(response, model);
        }
        RattachementCompte r = demande.get();
        int ecrits = rattachements.decider(r.getId(), r.getJetonHash(), RattachementCompte.Etat.EN_ATTENTE_ACCEPTATION,
                decision, Instant.now());
        if (ecrits != 1) {
            return introuvable(response, model);
        }
        log.info("Rattachement {} : {}", r.getId(), decision);
        return "redirect:" + BASE + "?resultat=" + resultat;
    }

    /**
     * Demande en attente designee par ce jeton, encore valable, et destinee a la personne connectee par Authelia ;
     * vide dans tous les autres cas, sans distinction.
     */
    private Optional<RattachementCompte> demandeDe(String jeton, Authentication auth, HttpServletRequest request) {
        if (jeton == null || !FORME_JETON.matcher(jeton).matches() || !parAuthelia(auth, request)) {
            return Optional.empty();
        }
        String empreinte = LicenceCles.hash(jeton);
        Optional<String> adresseConnectee = AdressesEmail.normaliser(auth.getName());
        if (adresseConnectee.isEmpty()) {
            return Optional.empty();
        }
        Instant maintenant = Instant.now();
        return rattachements.findByJetonHash(empreinte)
                .filter(r -> memeEmpreinte(r.getJetonHash(), empreinte))
                .filter(r -> r.getEtat() == RattachementCompte.Etat.EN_ATTENTE_ACCEPTATION)
                .filter(r -> r.getExpireA() != null && r.getExpireA().isAfter(maintenant))
                .filter(r -> identites.findById(r.getIdentiteId())
                        .filter(i -> i.getEtat() == IdentiteCompte.Etat.ACTIVE)
                        .flatMap(i -> AdressesEmail.normaliser(i.getEmail()))
                        .map(a -> a.equalsIgnoreCase(adresseConnectee.get()))
                        .orElse(false));
    }

    private static boolean parAuthelia(Authentication auth, HttpServletRequest request) {
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
            return false;
        }
        HttpSession session = request.getSession(false);
        return session != null && Boolean.TRUE.equals(session.getAttribute(CompteUniqueLogoutHandler.COMPTE_UNIQUE));
    }

    private static boolean memeEmpreinte(String stockee, String calculee) {
        return stockee != null && MessageDigest.isEqual(stockee.getBytes(StandardCharsets.US_ASCII),
                calculee.getBytes(StandardCharsets.US_ASCII));
    }

    /** Meme page pour tous les refus : aucune donnee de la demande ni de la personne. */
    private static String introuvable(HttpServletResponse response, Model model) {
        response.setStatus(HttpServletResponse.SC_NOT_FOUND);
        model.addAttribute("mode", "introuvable");
        model.addAttribute("message", null);
        return vue(model);
    }

    private static String vue(Model model) {
        model.addAttribute("titre", "Demande de rattachement");
        // Menu d'applications vide : la page est la meme pour toute personne connectee.
        model.addAttribute("tuiles", List.of());
        return VUE;
    }

    /** Le lien porte un secret : ni cache ni en-tete Referer vers une autre page. */
    private static void entetes(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("Referrer-Policy", "no-referrer");
    }
}
