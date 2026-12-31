package com.logicielpourtous.site.features.licence;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.logicielpourtous.site.features.commun.AnnuaireIdentites;
import com.logicielpourtous.site.features.commun.AnnuaireIndisponibleException;
import com.logicielpourtous.site.features.commun.IdentiteDejaDansAnnuaireException;

/**
 * Client GraphQL de lldap pour une configuration donnee (instancie et remplace a chaud par {@link AnnuaireLldap}). Un jeton est obtenu a chaque operation avec les identifiants de service
 * ({@code POST /auth/simple/login}), une seule tentative, delais bornes. Les identifiants ne sont jamais journalises ni inclus dans un message d'erreur.
 */
class LldapClient implements AnnuaireIdentites {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final String base;
    private final String utilisateur;
    private final String motDePasse;
    private final Duration delaiLecture;
    private final HttpClient http;

    /** Depuis les proprietes {@code app.lldap.*} : un echec d'adresse nomme la propriete fautive. */
    LldapClient(LldapProperties p) {
        this(adresseDePropriete(p.getUrl()), p.getServiceUser(), p.getServicePassword(), p.getDelaiConnexionMs(),
                p.getDelaiLectureMs());
    }

    /** Depuis des valeurs explicites ; adresse invalide : {@link IllegalArgumentException} au message neutre. */
    LldapClient(String url, String utilisateur, String motDePasse, int delaiConnexionMs, int delaiLectureMs) {
        this.base = validerUrl(url);
        this.utilisateur = utilisateur;
        this.motDePasse = motDePasse;
        this.delaiLecture = Duration.ofMillis(delaiLectureMs);
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofMillis(delaiConnexionMs))
                // Jamais de redirection suivie : un 307 renverrait les identifiants de service vers un autre serveur.
                .followRedirects(HttpClient.Redirect.NEVER).build();
    }

    private static String adresseDePropriete(String url) {
        try {
            validerUrl(url);
            return url;
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("app.lldap.url : " + e.getMessage());
        }
    }

    /** Adresse absolue http(s) avec hote, sinon echec au demarrage (message sans la valeur : elle peut porter des identifiants). */
    static String validerUrl(String brute) {
        String message = "L'adresse de l'annuaire doit etre une adresse absolue http ou https avec un hote.";
        String url = brute == null ? "" : brute.trim();
        try {
            URI uri = new URI(url);
            String schema = uri.getScheme();
            if (uri.getHost() == null || schema == null
                    || !(schema.equalsIgnoreCase("http") || schema.equalsIgnoreCase("https"))) {
                throw new IllegalArgumentException(message);
            }
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException(message);
        }
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    @Override
    public Optional<IdentiteAnnuaire> chercher(String email) throws AnnuaireIndisponibleException {
        String mail = normaliser(email);
        JsonNode data = graphql(jeton(),
                "query($v:String!){users(filters:{eq:{field:\"mail\",value:$v}}){id email creationDate}}", Map.of("v", mail));
        JsonNode users = data.path("users");
        if (!users.isArray()) {
            throw new AnnuaireIndisponibleException("Reponse lldap inattendue");
        }
        for (JsonNode u : users) {
            if (mail.equalsIgnoreCase(u.path("email").asText(""))) {
                return Optional.of(new IdentiteAnnuaire(u.path("id").asText(), u.path("email").asText(), true,
                        date(u.path("creationDate").asText(""))));
            }
        }
        return Optional.empty();
    }

    @Override
    public IdentiteAnnuaire creer(String email, String nom) throws AnnuaireIndisponibleException {
        String mail = normaliser(email);
        Map<String, Object> user = Map.of("id", mail, "email", mail, "displayName",
                nom == null || nom.isBlank() ? mail : nom.trim());
        JsonNode data = graphql(jeton(),
                "mutation($u:CreateUserInput!){createUser(user:$u){id email creationDate}}", Map.of("u", user));
        JsonNode cree = data.path("createUser");
        if (cree.path("id").asText("").isEmpty()) {
            throw new AnnuaireIndisponibleException("Reponse lldap inattendue");
        }
        return new IdentiteAnnuaire(cree.path("id").asText(), cree.path("email").asText(mail), true,
                date(cree.path("creationDate").asText("")));
    }

    /** Date ISO-8601 avec decalage de lldap, {@code null} si absente ou illisible (jamais une preuve). */
    private static Instant date(String texte) {
        if (texte == null || texte.isEmpty()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(texte).toInstant();
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /** Message d'erreur de lldap signalant un identifiant deja pris (base SQLite, PostgreSQL ou MySQL). */
    private static boolean doublon(JsonNode erreurs) {
        for (JsonNode e : erreurs) {
            String m = e.path("message").asText("").toLowerCase(Locale.ROOT);
            if (m.contains("unique constraint") || m.contains("duplicate") || m.contains("already exists")) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean envoyerInvitation(String email) throws AnnuaireIndisponibleException {
        Optional<IdentiteAnnuaire> identite = chercher(email);
        if (identite.isEmpty()) {
            return false;
        }
        String uid = identite.get().uid();
        HttpResponse<String> reponse = envoyer(() -> HttpRequest.newBuilder(URI.create(base + "/auth/reset/step1/"
                + URLEncoder.encode(uid, StandardCharsets.UTF_8).replace("+", "%20"))).timeout(delaiLecture)
                .POST(HttpRequest.BodyPublishers.noBody()).build());
        if (reponse.statusCode() / 100 != 2) {
            throw new AnnuaireIndisponibleException("lldap a refuse la reinitialisation (HTTP " + reponse.statusCode() + ")");
        }
        return true;
    }

    /**
     * Test de connexion : obtient un jeton avec les identifiants de service, rien d'autre. Un refus d'authentification
     * (HTTP 4xx) se distingue d'une panne (reseau, delai, HTTP 5xx, reponse inattendue). Ne leve jamais, ne journalise
     * rien et ne transporte aucune valeur.
     */
    ResultatTest tester() {
        try {
            String corps = JSON.writeValueAsString(Map.of("username", utilisateur, "password", motDePasse));
            HttpResponse<String> reponse = envoyer(() -> HttpRequest.newBuilder(URI.create(base + "/auth/simple/login"))
                    .timeout(delaiLecture).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(corps)).build());
            int code = reponse.statusCode();
            if (code / 100 == 4) {
                return ResultatTest.IDENTIFIANTS_REFUSES;
            }
            if (code / 100 != 2) {
                return ResultatTest.INJOIGNABLE;
            }
            return JSON.readTree(reponse.body()).path("token").asText("").isEmpty() ? ResultatTest.INJOIGNABLE
                    : ResultatTest.OK;
        } catch (IOException | AnnuaireIndisponibleException | RuntimeException e) {
            return ResultatTest.INJOIGNABLE;
        }
    }

    private String jeton() throws AnnuaireIndisponibleException {
        try {
            String corps = JSON.writeValueAsString(Map.of("username", utilisateur, "password", motDePasse));
            HttpResponse<String> reponse = envoyer(() -> HttpRequest.newBuilder(URI.create(base + "/auth/simple/login"))
                    .timeout(delaiLecture).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(corps)).build());
            if (reponse.statusCode() / 100 != 2) {
                throw new AnnuaireIndisponibleException("Authentification de service lldap refusee (HTTP " + reponse.statusCode() + ")");
            }
            String jeton = JSON.readTree(reponse.body()).path("token").asText("");
            if (jeton.isEmpty()) {
                throw new AnnuaireIndisponibleException("Reponse lldap inattendue");
            }
            return jeton;
        } catch (IOException e) {
            throw new AnnuaireIndisponibleException("Reponse lldap illisible");
        }
    }

    private JsonNode graphql(String jeton, String requeteGraphql, Map<String, Object> variables)
            throws AnnuaireIndisponibleException {
        try {
            String corps = JSON.writeValueAsString(Map.of("query", requeteGraphql, "variables", variables));
            HttpResponse<String> reponse = envoyer(() -> HttpRequest.newBuilder(URI.create(base + "/api/graphql"))
                    .timeout(delaiLecture).header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + jeton).POST(HttpRequest.BodyPublishers.ofString(corps)).build());
            if (reponse.statusCode() / 100 != 2) {
                throw new AnnuaireIndisponibleException("lldap a repondu HTTP " + reponse.statusCode());
            }
            JsonNode racine = JSON.readTree(reponse.body());
            if (racine != null && racine.path("errors").isArray() && doublon(racine.path("errors"))) {
                throw new IdentiteDejaDansAnnuaireException();
            }
            if (racine == null || racine.hasNonNull("errors") || !racine.path("data").isObject()) {
                throw new AnnuaireIndisponibleException("lldap a renvoye une erreur GraphQL ou un corps invalide");
            }
            return racine.path("data");
        } catch (IOException e) {
            // Cause volontairement non chainee : l'extrait de corps de Jackson peut contenir des e-mails ou un jeton.
            throw new AnnuaireIndisponibleException("Reponse lldap illisible");
        }
    }

    private HttpResponse<String> envoyer(Supplier<HttpRequest> construction) throws AnnuaireIndisponibleException {
        try {
            return http.send(construction.get(), HttpResponse.BodyHandlers.ofString());
        } catch (IllegalArgumentException | SecurityException e) {
            // Requete impossible a construire ou a envoyer (jeton aux caracteres illegaux...) : pas de cause chainee.
            throw new AnnuaireIndisponibleException("Requete lldap invalide");
        } catch (IOException e) {
            throw new AnnuaireIndisponibleException("lldap injoignable ou delai depasse", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AnnuaireIndisponibleException("Appel lldap interrompu", e);
        }
    }

    private static String normaliser(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }
}
