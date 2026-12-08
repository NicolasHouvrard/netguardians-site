package com.logicielpourtous.site.features.mail;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import jakarta.servlet.http.HttpSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.util.WebUtils;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.Serializable;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * Gère les flux OAuth2 pour les comptes mail Google et Microsoft.
 * Callbacks accessibles via /intra/mail/oauth/... (zone authentifiée admin).
 */
@Controller
@RequestMapping("/intra/mail")
public class MailOAuthController {

    private static final Logger log = LoggerFactory.getLogger(MailOAuthController.class);

    private static final String GOOGLE_AUTH_URL = "https://accounts.google.com/o/oauth2/v2/auth";
    private static final String MS_AUTH_BASE    = "https://login.microsoftonline.com";

    private static final String GOOGLE_SCOPES = "https://mail.google.com/ https://www.googleapis.com/auth/calendar";
    private static final String MS_SCOPES     = "Mail.ReadWrite Mail.Send Calendars.ReadWrite offline_access";

    /** Attribut de session : demandes d'autorisation en cours, indexées par leur {@code state}. */
    private static final String DEMANDES_EN_COURS = MailOAuthController.class.getName() + ".demandes";
    private static final int    MAX_DEMANDES      = 10;

    private final SecureRandom random = new SecureRandom();

    /** Compte mail visé et utilisateur à l'origine d'une demande d'autorisation. */
    private record Demande(Long accountId, Long userId) implements Serializable {}

    @Value("${app.oauth.redirect-base:http://localhost:8080}")
    private String redirectBase;

    private final MailAccountRepository accountRepository;
    private final GoogleMailService     googleMailService;
    private final MicrosoftMailService  microsoftMailService;

    public MailOAuthController(MailAccountRepository accountRepository,
                               GoogleMailService googleMailService,
                               MicrosoftMailService microsoftMailService) {
        this.accountRepository   = accountRepository;
        this.googleMailService   = googleMailService;
        this.microsoftMailService = microsoftMailService;
    }

    // ── Initiation Google ─────────────────────────────────────────────────────

    @GetMapping("/accounts/{id}/auth/google")
    public String initiateGoogle(@PathVariable Long id,
                                 @AuthenticationPrincipal CustomUserDetails principal,
                                 HttpSession session,
                                 RedirectAttributes ra) {
        if (principal == null) return "redirect:/login";
        return accountRepository.findById(id).map(account -> {
            if (account.getClientId() == null || account.getClientId().isBlank()) {
                ra.addFlashAttribute("errorMessage", "Veuillez d'abord enregistrer un Client ID Google.");
                return "redirect:/intra/mail/accounts";
            }
            String redirectUri = redirectBase + "/intra/mail/oauth/google/callback";
            String url = GOOGLE_AUTH_URL
                    + "?client_id=" + enc(account.getClientId())
                    + "&redirect_uri=" + enc(redirectUri)
                    + "&response_type=code"
                    + "&scope=" + enc(GOOGLE_SCOPES)
                    + "&access_type=offline"
                    + "&prompt=consent"
                    + "&state=" + ouvrirDemande(session, id, principal);
            return "redirect:" + url;
        }).orElse("redirect:/intra/mail/accounts");
    }

    /** Initiation Google depuis /mon-compte — crée ou réutilise le compte perso de l'utilisateur. */
    @GetMapping("/personal/auth/google")
    public String initiatePersonalGoogle(@AuthenticationPrincipal CustomUserDetails principal,
                                         HttpSession session,
                                         RedirectAttributes ra) {
        if (principal == null) return "redirect:/login";
        Long userId = principal.getUserId();

        // Cherche un compte partagé Google avec clientId pour en hériter les credentials
        MailAccount template = accountRepository.findAll().stream()
                .filter(a -> a.getAuthType() == MailAccount.AuthType.GOOGLE_OAUTH2)
                .filter(a -> a.getClientId() != null)
                .findFirst().orElse(null);

        if (template == null) {
            ra.addFlashAttribute("errorMessage", "Aucune configuration Google OAuth disponible. Contactez l'administrateur.");
            return "redirect:/mon-compte?tab=agenda";
        }

        // Crée ou réutilise le compte perso
        MailAccount personal = accountRepository
                .findFirstByUserIdAndAuthTypeInAndAccessTokenIsNotNull(userId,
                        List.of(MailAccount.AuthType.GOOGLE_OAUTH2))
                .orElseGet(() -> {
                    MailAccount a = new MailAccount();
                    a.setName("Agenda de " + principal.getFullName());
                    a.setAuthType(MailAccount.AuthType.GOOGLE_OAUTH2);
                    a.setUsername(principal.getUsername());
                    a.setClientId(template.getClientId());
                    a.setClientSecret(template.getClientSecret());
                    a.setUserId(userId);
                    return accountRepository.save(a);
                });

        String redirectUri = redirectBase + "/intra/mail/oauth/google/callback";
        String url = GOOGLE_AUTH_URL
                + "?client_id=" + enc(personal.getClientId())
                + "&redirect_uri=" + enc(redirectUri)
                + "&response_type=code"
                + "&scope=" + enc(GOOGLE_SCOPES)
                + "&access_type=offline"
                + "&prompt=consent"
                + "&state=" + ouvrirDemande(session, personal.getId(), principal);
        return "redirect:" + url;
    }

    // ── Callback Google ───────────────────────────────────────────────────────

    @GetMapping("/oauth/google/callback")
    public String googleCallback(@RequestParam(required = false) String code,
                                 @RequestParam(required = false) String state,
                                 @RequestParam(required = false) String error,
                                 @AuthenticationPrincipal CustomUserDetails principal,
                                 HttpSession session,
                                 RedirectAttributes ra) {
        if (error != null) {
            ra.addFlashAttribute("errorMessage", "Autorisation Google refusée : " + error);
            return retour(principal);
        }
        if (code == null || state == null) {
            ra.addFlashAttribute("errorMessage", "Réponse Google invalide.");
            return retour(principal);
        }
        Long accountId = consommerDemande(session, state, principal);
        if (accountId == null) {
            ra.addFlashAttribute("errorMessage", "Réponse Google invalide.");
            return retour(principal);
        }
        try {
            MailAccount account = accountRepository.findById(accountId).orElseThrow();
            if (!peutRaccorder(account, principal)) {
                ra.addFlashAttribute("errorMessage", "Réponse Google invalide.");
                return retour(principal);
            }
            String redirectUri = redirectBase + "/intra/mail/oauth/google/callback";
            googleMailService.exchangeCode(account, code, redirectUri);
            // Associe l'utilisateur si c'est son compte perso
            if (account.getUserId() != null) {
                ra.addFlashAttribute("successMessage", "Votre agenda Google est connecté.");
                return "redirect:/mon-compte?tab=agenda";
            }
            ra.addFlashAttribute("successMessage", "Compte Google connecté avec succès.");
        } catch (Exception e) {
            log.error("Erreur callback Google OAuth : {}", e.getMessage());
            ra.addFlashAttribute("errorMessage", "Erreur lors de la connexion Google : " + e.getMessage());
        }
        return retour(principal);
    }

    // ── Initiation Microsoft ──────────────────────────────────────────────────

    @GetMapping("/accounts/{id}/auth/microsoft")
    public String initiateMicrosoft(@PathVariable Long id,
                                    @AuthenticationPrincipal CustomUserDetails principal,
                                    HttpSession session,
                                    RedirectAttributes ra) {
        if (principal == null) return "redirect:/login";
        return accountRepository.findById(id).map(account -> {
            if (account.getClientId() == null || account.getClientId().isBlank()) {
                ra.addFlashAttribute("errorMessage", "Veuillez d'abord enregistrer un Client ID Microsoft.");
                return "redirect:/intra/mail/accounts";
            }
            String tenant = account.getMsTenantId() != null ? account.getMsTenantId() : "common";
            String redirectUri = redirectBase + "/intra/mail/oauth/microsoft/callback";
            String url = MS_AUTH_BASE + "/" + tenant + "/oauth2/v2.0/authorize"
                    + "?client_id=" + enc(account.getClientId())
                    + "&redirect_uri=" + enc(redirectUri)
                    + "&response_type=code"
                    + "&scope=" + enc(MS_SCOPES)
                    + "&response_mode=query"
                    + "&state=" + ouvrirDemande(session, id, principal);
            return "redirect:" + url;
        }).orElse("redirect:/intra/mail/accounts");
    }

    // ── Callback Microsoft ────────────────────────────────────────────────────

    @GetMapping("/oauth/microsoft/callback")
    public String microsoftCallback(@RequestParam(required = false) String code,
                                    @RequestParam(required = false) String state,
                                    @RequestParam(required = false) String error,
                                    @RequestParam(name = "error_description", required = false) String errorDescription,
                                    @AuthenticationPrincipal CustomUserDetails principal,
                                    HttpSession session,
                                    RedirectAttributes ra) {
        if (error != null) {
            ra.addFlashAttribute("errorMessage", "Autorisation Microsoft refusée : " + errorDescription);
            return retour(principal);
        }
        if (code == null || state == null) {
            ra.addFlashAttribute("errorMessage", "Réponse Microsoft invalide.");
            return retour(principal);
        }
        Long accountId = consommerDemande(session, state, principal);
        if (accountId == null) {
            ra.addFlashAttribute("errorMessage", "Réponse Microsoft invalide.");
            return retour(principal);
        }
        try {
            MailAccount account = accountRepository.findById(accountId).orElseThrow();
            if (!peutRaccorder(account, principal)) {
                ra.addFlashAttribute("errorMessage", "Réponse Microsoft invalide.");
                return retour(principal);
            }
            String redirectUri = redirectBase + "/intra/mail/oauth/microsoft/callback";
            microsoftMailService.exchangeCode(account, code, redirectUri);
            ra.addFlashAttribute("successMessage", "Compte Microsoft connecté avec succès.");
        } catch (Exception e) {
            log.error("Erreur callback Microsoft OAuth : {}", e.getMessage());
            ra.addFlashAttribute("errorMessage", "Erreur lors de la connexion Microsoft : " + e.getMessage());
        }
        return retour(principal);
    }

    // ── Demandes d'autorisation ───────────────────────────────────────────────

    /** Mémorise une demande en session et renvoie son {@code state} aléatoire (256 bits). */
    private String ouvrirDemande(HttpSession session, Long accountId, CustomUserDetails principal) {
        byte[] alea = new byte[32];
        random.nextBytes(alea);
        String state = Base64.getUrlEncoder().withoutPadding().encodeToString(alea);
        synchronized (WebUtils.getSessionMutex(session)) {
            LinkedHashMap<String, Demande> demandes = demandes(session);
            demandes.put(state, new Demande(accountId, principal.getUserId()));
            // Au-delà de la borne, la demande la plus ancienne est abandonnée.
            while (demandes.size() > MAX_DEMANDES) {
                demandes.remove(demandes.keySet().iterator().next());
            }
            session.setAttribute(DEMANDES_EN_COURS, demandes);
        }
        return state;
    }

    /**
     * Retire la demande (usage unique) et renvoie le compte visé, ou {@code null} si le {@code state}
     * est inconnu de la session ou a été émis pour un autre utilisateur.
     */
    private Long consommerDemande(HttpSession session, String state, CustomUserDetails principal) {
        synchronized (WebUtils.getSessionMutex(session)) {
            LinkedHashMap<String, Demande> demandes = demandes(session);
            Demande demande = demandes.remove(state);
            session.setAttribute(DEMANDES_EN_COURS, demandes);
            if (demande == null || principal == null || !demande.userId().equals(principal.getUserId())) {
                return null;
            }
            return demande.accountId();
        }
    }

    @SuppressWarnings("unchecked")
    private LinkedHashMap<String, Demande> demandes(HttpSession session) {
        Object demandes = session.getAttribute(DEMANDES_EN_COURS);
        return demandes != null ? (LinkedHashMap<String, Demande>) demandes : new LinkedHashMap<>();
    }

    /**
     * Page de retour d'un rappel : la liste des boîtes (réservée à ADMIN) pour un administrateur, sinon l'onglet agenda
     * de « Mon compte », pour qu'un autre compte ne finisse jamais sur une page interdite.
     */
    private String retour(CustomUserDetails principal) {
        boolean admin = principal != null && principal.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
        return admin ? "redirect:/intra/mail/accounts" : "redirect:/mon-compte?tab=agenda";
    }

    /** Un compte personnel se raccorde par son propriétaire ; tout autre compte exige le rôle ADMIN. */
    private boolean peutRaccorder(MailAccount account, CustomUserDetails principal) {
        boolean proprietaire = account.getUserId() != null && account.getUserId().equals(principal.getUserId());
        return proprietaire || principal.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
    }

    // ── Utilitaire ────────────────────────────────────────────────────────────

    private String enc(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
