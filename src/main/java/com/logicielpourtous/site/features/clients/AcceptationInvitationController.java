package com.logicielpourtous.site.features.clients;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Conditional;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.savedrequest.HttpSessionRequestCache;
import org.springframework.security.web.savedrequest.RequestCache;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import com.logicielpourtous.site.features.clients.InvitationsSocieteService.InvitationVue;
import com.logicielpourtous.site.features.clients.InvitationsSocieteService.ResultatAcceptation;
import com.logicielpourtous.site.features.commun.SurMaitre;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Maitre : page ou une personne accepte ou refuse l'invitation a rejoindre une societe
 * ({@code /compte/invitation/{jeton}}, lien recu par e-mail).
 * <ul>
 * <li>Accepter ou refuser exige une connexion avec l'adresse de l'invitation (un compte local convient). Sans session, le
 * lien ouvre seulement un mini-ecran « continuer » (sans donnee de l'invitation) dont le POST cree l'identite de l'adresse
 * invitee (annuaire) ; rien n'existe avant cette ouverture.</li>
 * <li>Le jeton du lien n'est jamais stocke : seule son empreinte sert a retrouver l'invitation, qui ne sert qu'une
 * fois et expire. Les controles et l'ajout du membre sont dans {@link InvitationsSocieteService}.</li>
 * <li>Tout refus (jeton mal forme, inconnu, expire, deja utilise, autre personne, compte non eligible, societe
 * modifiee, ajout impossible) : la meme page « invitation introuvable » (404).</li>
 * <li>Les POST exigent le jeton CSRF (voir {@code SecurityConfig.csrfCible()}).</li>
 * <li>La page de resultat ({@code ?resultat=...}) ne lit aucune donnee de session : la session de l'invite peut etre
 * fermee par la revalidation des appartenances des l'ajout.</li>
 * </ul>
 */
@Controller
@RequestMapping(AcceptationInvitationController.BASE)
@Conditional(SurMaitre.class)
public class AcceptationInvitationController {

    static final String BASE = "/compte/invitation";

    private static final Logger log = LoggerFactory.getLogger(AcceptationInvitationController.class);

    private static final String VUE = "licence/acceptation-invitation";

    private static final RequestCache MEMOIRE = new HttpSessionRequestCache();

    /** Messages apres une decision : liste fermee, indexee par le parametre {@code resultat}. */
    private static final Map<String, String> RESULTATS = Map.of(
            "acceptee", "Invitation acceptée. Reconnectez-vous pour accéder à l'espace de la société.",
            "refusee", "Invitation refusée. Aucun accès n'a été créé.");

    private static final DateTimeFormatter FORMAT_DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
            .withZone(ZoneId.of("Europe/Paris"));

    private final InvitationsSocieteService service;

    public AcceptationInvitationController(InvitationsSocieteService service) {
        this.service = service;
    }

    /** Page de resultat (sans session) : message d'une decision, ou rappel d'utiliser le lien recu. */
    @GetMapping
    public String resultat(@RequestParam(name = "resultat", required = false) String resultat, Model model,
                           HttpServletResponse response) {
        entetes(response);
        model.addAttribute("mode", "fini");
        model.addAttribute("message", resultat == null ? null : RESULTATS.get(resultat));
        return vue(model);
    }

    @GetMapping("/{jeton}")
    public String afficher(@PathVariable String jeton, Authentication auth, HttpServletRequest requete,
                           HttpServletResponse response, Model model) {
        entetes(response);
        Optional<String> adresse = adresse(auth);
        if (adresse.isEmpty()) {
            // Sans session : le lien est memorise ; apres connexion, un compte sans droit y revient (ComptesSansDroitFiltre), un compte
            // qui a deja des droits rouvre le lien (sans effet sinon). Puis mini-ecran
            // sans aucune donnee de l'invitation (la creation de l'identite se fait au POST).
            MEMOIRE.saveRequest(requete, response);
            if (!service.ouvrableSansCompte(jeton)) {
                return introuvable(response, model);
            }
            model.addAttribute("mode", "anonyme");
            model.addAttribute("jeton", jeton);
            return vue(model);
        }
        Optional<InvitationVue> invitation = service.consulter(jeton, adresse.get());
        if (invitation.isEmpty()) {
            return introuvable(response, model);
        }
        InvitationVue i = invitation.get();
        model.addAttribute("mode", "demande");
        model.addAttribute("jeton", jeton);
        model.addAttribute("role", i.role());
        model.addAttribute("nomInviteur", i.nomInviteur());
        model.addAttribute("expireLe", FORMAT_DATE.format(i.expireA()));
        return vue(model);
    }

    /**
     * Ouverture du lien sans session : cree l'identite de l'adresse invitee (l'annuaire lui envoie l'invitation a definir
     * son mot de passe). Reponse uniforme (200) pour tout lien ouvrable, 404 sinon ; jamais d'information sur l'adresse.
     */
    @PostMapping("/{jeton}/continuer")
    public String continuer(@PathVariable String jeton, HttpServletResponse response, Model model) {
        entetes(response);
        if (!service.ouvrirSansCompte(jeton)) {
            return introuvable(response, model);
        }
        model.addAttribute("mode", "continue");
        return vue(model);
    }

    @PostMapping("/{jeton}/accepter")
    public String accepter(@PathVariable String jeton, Authentication auth, HttpServletResponse response, Model model) {
        entetes(response);
        Optional<String> adresse = adresse(auth);
        if (adresse.isEmpty() || service.accepter(jeton, adresse.get()) != ResultatAcceptation.ACCEPTEE) {
            return introuvable(response, model);
        }
        log.info("Invitation de membre acceptée");
        return "redirect:" + BASE + "?resultat=acceptee";
    }

    @PostMapping("/{jeton}/refuser")
    public String refuser(@PathVariable String jeton, Authentication auth, HttpServletResponse response, Model model) {
        entetes(response);
        Optional<String> adresse = adresse(auth);
        if (adresse.isEmpty() || !service.refuser(jeton, adresse.get())) {
            return introuvable(response, model);
        }
        log.info("Invitation de membre refusée");
        return "redirect:" + BASE + "?resultat=refusee";
    }

    /** Adresse de la personne connectee ; vide pour un visiteur anonyme. */
    private static Optional<String> adresse(Authentication auth) {
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
            return Optional.empty();
        }
        return Optional.ofNullable(auth.getName());
    }

    /** Meme page pour tous les refus : aucune donnee de l'invitation ni de la personne. */
    private static String introuvable(HttpServletResponse response, Model model) {
        response.setStatus(HttpServletResponse.SC_NOT_FOUND);
        model.addAttribute("mode", "introuvable");
        model.addAttribute("message", null);
        return vue(model);
    }

    private static String vue(Model model) {
        model.addAttribute("titre", "Invitation");
        // Menu d'applications vide : la page est la meme pour toute personne.
        model.addAttribute("tuiles", List.of());
        return VUE;
    }

    /** Le lien porte un secret : ni cache ni en-tete Referer vers une autre page. */
    private static void entetes(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("Referrer-Policy", "no-referrer");
    }
}
