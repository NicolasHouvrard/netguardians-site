package com.logicielpourtous.site.features.supplier.ingram;

import com.google.gson.reflect.TypeToken;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Type;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/**
 * Petit client HTTP de l'API Ingram Micro (remplace le SDK officiel xi.sdk.resellers, distribue
 * uniquement par un depot Maven prive).
 *
 * <p>Chaque methode reproduit la requete qu'emettait le SDK 1.1.0 : meme methode HTTP, meme
 * chemin, memes parametres de requete (dans le meme ordre, meme encodage), memes en-tetes
 * (dont {@code User-Agent} et {@code Accept-Encoding: gzip}) et meme corps JSON. Les erreurs
 * HTTP levent une {@link IngramApiException} equivalente a celle du SDK.
 *
 * <p>Une instance est liee a une URL de base, a un jeton porteur facultatif et a un delai de
 * reponse ; elle est sans etat et reutilisable.
 */
public class IngramClient {

    /** User-Agent qu'envoyait le SDK (conserve pour ne rien changer cote Ingram). */
    static final String USER_AGENT = "OpenAPI-Generator/1.0.0/java";
    static final String JSON_UTF8 = "application/json; charset=utf-8";

    /** Delais par defaut du SDK quand rien n'etait configure (cas de l'appel du jeton). */
    public static final Duration DELAI_DEFAUT = Duration.ofSeconds(10);

    private static final Pattern JSON_MIME =
            Pattern.compile("(?i)^(application/json|[^;/ \t]+/[^;/ \t]+[+]json)[ \t]*(;.*)?$");

    private static final Map<Duration, HttpClient> CLIENTS = new ConcurrentHashMap<>();

    private final String basePath;
    private final String bearerToken;
    private final Duration connectTimeout;
    private final Duration readTimeout;

    /**
     * @param basePath       URL de base (ex. https://api.ingrammicro.com:443), sans barre finale
     * @param bearerToken    jeton OAuth, ou null pour l'appel du jeton lui-meme
     * @param connectTimeout delai d'etablissement de la connexion
     * @param readTimeout    delai maximal d'attente de la reponse
     */
    public IngramClient(String basePath, String bearerToken, Duration connectTimeout, Duration readTimeout) {
        this.basePath = basePath;
        this.bearerToken = bearerToken;
        this.connectTimeout = connectTimeout;
        this.readTimeout = readTimeout;
    }

    public String getBasePath() {
        return basePath;
    }

    // ── Jeton OAuth ────────────────────────────────────────────────────────────

    /** Reponse de l'appel du jeton (seul access_token est utilise). */
    public static class AccessTokenResponse {
        @com.google.gson.annotations.SerializedName("access_token")
        private String accessToken;

        public String getAccessToken() { return accessToken; }
    }

    /** GET /oauth/oauth20/token?grant_type=..&client_id=..&client_secret=.. (sans jeton porteur). */
    public AccessTokenResponse obtenirJeton(String grantType, String clientId, String clientSecret)
            throws IngramApiException {
        exiger(grantType, "grantType", "getAccesstoken");
        exiger(clientId, "clientId", "getAccesstoken");
        exiger(clientSecret, "clientSecret", "getAccesstoken");
        List<String[]> query = new ArrayList<>();
        ajouter(query, "grant_type", grantType);
        ajouter(query, "client_id", clientId);
        ajouter(query, "client_secret", clientSecret);
        return executer("GET", "/oauth/oauth20/token", query, Map.of(), null, AccessTokenResponse.class);
    }

    // ── Catalogue ──────────────────────────────────────────────────────────────

    /**
     * GET /resellers/v6/catalog. Parametres simples d'abord (pageNumber, pageSize, category),
     * puis les listes repetees (vendor=..&vendor=.., keyword=..), comme le SDK.
     */
    public IngramCatalogue.ProductSearchResponse rechercherCatalogue(
            String imCustomerNumber, String imCorrelationId, String imCountryCode,
            Integer pageNumber, Integer pageSize, String imSenderId,
            List<String> vendors, List<String> keywords, String category) throws IngramApiException {
        exiger(imCustomerNumber, "imCustomerNumber", "getResellerV6Productsearch");
        exiger(imCorrelationId, "imCorrelationID", "getResellerV6Productsearch");
        exiger(imCountryCode, "imCountryCode", "getResellerV6Productsearch");
        exiger(imSenderId, "imSenderID", "getResellerV6Productsearch");
        List<String[]> query = new ArrayList<>();
        ajouter(query, "pageNumber", pageNumber);
        ajouter(query, "pageSize", pageSize);
        ajouter(query, "category", category);
        ajouterMulti(query, "vendor", vendors);
        ajouterMulti(query, "keyword", keywords);
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("IM-CustomerNumber", imCustomerNumber);
        headers.put("IM-CountryCode", imCountryCode);
        headers.put("IM-SenderID", imSenderId);
        headers.put("IM-CorrelationID", imCorrelationId);
        return executer("GET", "/resellers/v6/catalog", query, headers, null,
                IngramCatalogue.ProductSearchResponse.class);
    }

    /**
     * POST /resellers/v6/catalog/priceandavailability
     * ?includeAvailability=..&includePricing=..&includeProductAttributes=..
     */
    public List<IngramCatalogue.PriceAndAvailability> prixEtDisponibilite(
            Boolean includeAvailability, Boolean includePricing,
            String imCustomerNumber, String imCountryCode, String imCorrelationId,
            IngramCatalogue.PriceAndAvailabilityRequest corps,
            Boolean includeProductAttributes, String imSenderId) throws IngramApiException {
        exiger(includeAvailability, "includeAvailability", "postPriceandavailability");
        exiger(includePricing, "includePricing", "postPriceandavailability");
        exiger(imCustomerNumber, "imCustomerNumber", "postPriceandavailability");
        exiger(imCountryCode, "imCountryCode", "postPriceandavailability");
        exiger(imCorrelationId, "imCorrelationID", "postPriceandavailability");
        exiger(corps, "priceAndAvailabilityRequest", "postPriceandavailability");
        List<String[]> query = new ArrayList<>();
        ajouter(query, "includeAvailability", includeAvailability);
        ajouter(query, "includePricing", includePricing);
        ajouter(query, "includeProductAttributes", includeProductAttributes);
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("IM-CustomerNumber", imCustomerNumber);
        headers.put("IM-CountryCode", imCountryCode);
        headers.put("IM-CorrelationID", imCorrelationId);
        if (imSenderId != null) headers.put("IM-SenderID", imSenderId);
        Type type = new TypeToken<List<IngramCatalogue.PriceAndAvailability>>() { }.getType();
        return executer("POST", "/resellers/v6/catalog/priceandavailability", query, headers, corps, type);
    }

    // ── Commandes ──────────────────────────────────────────────────────────────

    /** POST /resellers/v6/orders. */
    public IngramCommandes.OrderCreateResponse creerCommande(
            String imCustomerNumber, String imCountryCode, String imCorrelationId,
            IngramCommandes.OrderCreateRequest corps, String imSenderId) throws IngramApiException {
        exiger(imCustomerNumber, "imCustomerNumber", "postCreateorderV6");
        exiger(imCountryCode, "imCountryCode", "postCreateorderV6");
        exiger(imCorrelationId, "imCorrelationID", "postCreateorderV6");
        exiger(corps, "orderCreateRequest", "postCreateorderV6");
        return executer("POST", "/resellers/v6/orders", List.of(),
                enTetesStandard(imCustomerNumber, imCountryCode, imCorrelationId, "IM-SenderID", imSenderId),
                corps, IngramCommandes.OrderCreateResponse.class);
    }

    /** GET /resellers/v6.1/orders/{ordernumber}. */
    public IngramCommandes.OrderDetail detailCommande(
            String ingramOrderNumber, String imCustomerNumber, String imCountryCode,
            String imCorrelationId, String imSenderId) throws IngramApiException {
        exiger(ingramOrderNumber, "ordernumber", "getOrderdetailsV61");
        exiger(imCustomerNumber, "imCustomerNumber", "getOrderdetailsV61");
        exiger(imCountryCode, "imCountryCode", "getOrderdetailsV61");
        exiger(imCorrelationId, "imCorrelationID", "getOrderdetailsV61");
        return executer("GET", "/resellers/v6.1/orders/" + echapper(ingramOrderNumber), List.of(),
                enTetesStandard(imCustomerNumber, imCountryCode, imCorrelationId, "IM-SenderID", imSenderId),
                null, IngramCommandes.OrderDetail.class);
    }

    /** GET /resellers/v6/orders/search?customerOrderNumber=..&pageSize=..&pageNumber=.. */
    public IngramCommandes.OrderSearchResponse rechercherCommandes(
            String imCustomerNumber, String imCountryCode, String imCorrelationId, String imSenderId,
            String customerOrderNumber, Integer pageSize, Integer pageNumber) throws IngramApiException {
        exiger(imCustomerNumber, "imCustomerNumber", "getResellersV6Ordersearch");
        exiger(imCountryCode, "imCountryCode", "getResellersV6Ordersearch");
        exiger(imCorrelationId, "imCorrelationID", "getResellersV6Ordersearch");
        List<String[]> query = new ArrayList<>();
        ajouter(query, "customerOrderNumber", customerOrderNumber);
        ajouter(query, "pageSize", pageSize);
        ajouter(query, "pageNumber", pageNumber);
        return executer("GET", "/resellers/v6/orders/search", query,
                enTetesStandard(imCustomerNumber, imCountryCode, imCorrelationId, "IM-SenderID", imSenderId),
                null, IngramCommandes.OrderSearchResponse.class);
    }

    // ── Factures ───────────────────────────────────────────────────────────────

    /**
     * GET /resellers/v6/invoices?[orderNumber=..][customerOrderNumber=..]&pageSize=..&pageNumber=..
     * L'API factures identifie l'application par l'en-tete IM-ApplicationID (et non IM-SenderID).
     */
    public IngramFactures.InvoiceSearchResponse rechercherFactures(
            String imApplicationId, String imCustomerNumber, String imCountryCode, String imCorrelationId,
            String orderNumber, String customerOrderNumber, Integer pageSize, Integer pageNumber)
            throws IngramApiException {
        exiger(imApplicationId, "imApplicationID", "getResellersV6Invoicesearch");
        exiger(imCustomerNumber, "imCustomerNumber", "getResellersV6Invoicesearch");
        exiger(imCountryCode, "imCountryCode", "getResellersV6Invoicesearch");
        exiger(imCorrelationId, "imCorrelationID", "getResellersV6Invoicesearch");
        List<String[]> query = new ArrayList<>();
        ajouter(query, "orderNumber", orderNumber);
        ajouter(query, "customerOrderNumber", customerOrderNumber);
        ajouter(query, "pageSize", pageSize);
        ajouter(query, "pageNumber", pageNumber);
        return executer("GET", "/resellers/v6/invoices", query,
                enTetesStandard(imCustomerNumber, imCountryCode, imCorrelationId, "IM-ApplicationID", imApplicationId),
                null, IngramFactures.InvoiceSearchResponse.class);
    }

    /** GET /resellers/v6.1/invoices/{invoiceNumber}?includeSerialNumbers=.. */
    public IngramFactures.InvoiceDetail detailFacture(
            String invoiceNumber, String imCustomerNumber, String imCountryCode, String imCorrelationId,
            String imApplicationId, Boolean includeSerialNumbers) throws IngramApiException {
        exiger(invoiceNumber, "invoiceNumber", "getInvoicedetailsV61");
        exiger(imCustomerNumber, "imCustomerNumber", "getInvoicedetailsV61");
        exiger(imCountryCode, "imCountryCode", "getInvoicedetailsV61");
        exiger(imCorrelationId, "imCorrelationID", "getInvoicedetailsV61");
        exiger(imApplicationId, "imApplicationID", "getInvoicedetailsV61");
        List<String[]> query = new ArrayList<>();
        ajouter(query, "includeSerialNumbers", includeSerialNumbers);
        return executer("GET", "/resellers/v6.1/invoices/" + echapper(invoiceNumber), query,
                enTetesStandard(imCustomerNumber, imCountryCode, imCorrelationId, "IM-ApplicationID", imApplicationId),
                null, IngramFactures.InvoiceDetail.class);
    }

    // ── Mecanique HTTP ─────────────────────────────────────────────────────────

    private static Map<String, String> enTetesStandard(String customerNumber, String countryCode,
                                                       String correlationId, String nomIdApp, String idApp) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("IM-CustomerNumber", customerNumber);
        headers.put("IM-CountryCode", countryCode);
        headers.put("IM-CorrelationID", correlationId);
        if (idApp != null) headers.put(nomIdApp, idApp);
        return headers;
    }

    private static void exiger(Object valeur, String nom, String operation) throws IngramApiException {
        if (valeur == null) {
            throw new IngramApiException("Missing the required parameter '" + nom
                    + "' when calling " + operation + "(Async)");
        }
    }

    private static void ajouter(List<String[]> query, String nom, Object valeur) {
        if (valeur != null) query.add(new String[]{nom, String.valueOf(valeur)});
    }

    private static void ajouterMulti(List<String[]> query, String nom, List<String> valeurs) {
        if (valeurs == null) return;
        for (String v : valeurs) {
            if (v != null) query.add(new String[]{nom, v});
        }
    }

    /** Encodage du SDK : URLEncoder UTF-8 puis « + » remplace par « %20 ». */
    static String echapper(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private <T> T executer(String methode, String chemin, List<String[]> query, Map<String, String> headers,
                           Object corps, Type typeRetour) throws IngramApiException {
        StringBuilder url = new StringBuilder(basePath).append(chemin);
        for (int i = 0; i < query.size(); i++) {
            url.append(i == 0 ? '?' : '&')
               .append(echapper(query.get(i)[0])).append('=').append(echapper(query.get(i)[1]));
        }

        HttpRequest.Builder req;
        try {
            req = HttpRequest.newBuilder(URI.create(url.toString()));
        } catch (IllegalArgumentException e) {
            throw new IngramApiException(e);
        }
        req.timeout(readTimeout)
           .header("Accept", "application/json")
           .header("Accept-Encoding", "gzip")
           .header("User-Agent", USER_AGENT);
        if (bearerToken != null) req.header("Authorization", "Bearer " + bearerToken);
        headers.forEach(req::header);
        if (corps != null) {
            req.header("Content-Type", JSON_UTF8)
               .method(methode, HttpRequest.BodyPublishers.ofString(IngramJson.GSON.toJson(corps), StandardCharsets.UTF_8));
        } else {
            req.method(methode, HttpRequest.BodyPublishers.noBody());
        }

        HttpResponse<byte[]> rep;
        try {
            rep = client(connectTimeout).send(req.build(), HttpResponse.BodyHandlers.ofByteArray());
        } catch (IOException e) {
            throw new IngramApiException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IngramApiException(e);
        }

        Map<String, List<String>> enTetes = rep.headers().map();
        String texte;
        try {
            texte = lireCorps(rep);
        } catch (IOException e) {
            throw new IngramApiException(e);
        }
        int code = rep.statusCode();
        if (code < 200 || code >= 300) {
            throw new IngramApiException(raison(rep), code, enTetes, texte);
        }
        if (code == 204 || texte == null || texte.isEmpty()) {
            return null;
        }
        String contentType = rep.headers().firstValue("Content-Type").orElse("application/json");
        if (JSON_MIME.matcher(contentType).matches() || "*/*".equals(contentType)) {
            return IngramJson.GSON.fromJson(texte, typeRetour);
        }
        if (typeRetour == String.class) {
            @SuppressWarnings("unchecked") T t = (T) texte;
            return t;
        }
        throw new IngramApiException("Content type \"" + contentType + "\" is not supported for type: "
                + typeRetour, code, enTetes, texte);
    }

    private static String lireCorps(HttpResponse<byte[]> rep) throws IOException {
        byte[] octets = rep.body();
        if (octets == null) return null;
        boolean gzip = rep.headers().firstValue("Content-Encoding")
                .map(v -> v.equalsIgnoreCase("gzip")).orElse(false);
        if (gzip && octets.length > 0) {
            try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(octets))) {
                octets = in.readAllBytes();
            }
        }
        return new String(octets, StandardCharsets.UTF_8);
    }

    /**
     * Libelle HTTP (« Unauthorized »...) : OkHttp, utilise par le SDK, renvoyait la phrase de statut
     * en HTTP/1.1 et une chaine vide en HTTP/2. Le client JDK ne l'expose pas : on reprend les
     * libelles standard en HTTP/1.1.
     */
    private static String raison(HttpResponse<?> rep) {
        if (rep.version() == HttpClient.Version.HTTP_2) return "";
        return switch (rep.statusCode()) {
            case 400 -> "Bad Request";
            case 401 -> "Unauthorized";
            case 403 -> "Forbidden";
            case 404 -> "Not Found";
            case 405 -> "Method Not Allowed";
            case 408 -> "Request Timeout";
            case 409 -> "Conflict";
            case 415 -> "Unsupported Media Type";
            case 422 -> "Unprocessable Entity";
            case 429 -> "Too Many Requests";
            case 500 -> "Internal Server Error";
            case 502 -> "Bad Gateway";
            case 503 -> "Service Unavailable";
            case 504 -> "Gateway Timeout";
            default -> "";
        };
    }

    /** Un client JDK par delai de connexion ; suit les redirections comme OkHttp. */
    private static HttpClient client(Duration connectTimeout) {
        return CLIENTS.computeIfAbsent(connectTimeout, d -> HttpClient.newBuilder()
                .connectTimeout(d)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build());
    }
}
