package com.logicielpourtous.site.features.supplier.ingram;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.zip.GZIPOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Verifie, contre un faux serveur HTTP local (sans Spring ni base), que {@link IngramClient}
 * emet les memes requetes que l'ancien SDK xi.sdk.resellers 1.1.0 et lit ses reponses.
 *
 * <p>Les valeurs attendues (chemins, ordre et encodage des parametres, en-tetes, corps JSON
 * octet pour octet) proviennent d'une capture des requetes reellement emises par le SDK
 * contre un serveur equivalent.
 */
class IngramClientTest {

    /** Derniere requete recue par le faux serveur. */
    private static final class Requete {
        String methode;
        String uri;
        Headers enTetes;
        String corps;
    }

    private HttpServer serveur;
    private volatile Requete derniere;
    private volatile int codeReponse = 200;
    private volatile String corpsReponse = "{}";
    private volatile boolean gzip;

    @BeforeEach
    void demarrer() throws IOException {
        serveur = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        serveur.createContext("/", echange -> {
            Requete r = new Requete();
            r.methode = echange.getRequestMethod();
            r.uri = echange.getRequestURI().getRawPath()
                    + (echange.getRequestURI().getRawQuery() != null ? "?" + echange.getRequestURI().getRawQuery() : "");
            r.enTetes = echange.getRequestHeaders();
            r.corps = new String(echange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            derniere = r;
            byte[] sortie = corpsReponse.getBytes(StandardCharsets.UTF_8);
            if (gzip) {
                ByteArrayOutputStream tampon = new ByteArrayOutputStream();
                try (GZIPOutputStream gz = new GZIPOutputStream(tampon)) {
                    gz.write(sortie);
                }
                sortie = tampon.toByteArray();
                echange.getResponseHeaders().add("Content-Encoding", "gzip");
            }
            echange.getResponseHeaders().add("Content-Type", "application/json");
            echange.sendResponseHeaders(codeReponse, sortie.length);
            echange.getResponseBody().write(sortie);
            echange.close();
        });
        serveur.start();
    }

    @AfterEach
    void arreter() {
        serveur.stop(0);
    }

    private String base() {
        return "http://127.0.0.1:" + serveur.getAddress().getPort();
    }

    private IngramClient client(String jeton) {
        return new IngramClient(base(), jeton, Duration.ofSeconds(5), Duration.ofSeconds(5));
    }

    // ── Jeton OAuth ────────────────────────────────────────────────────────────

    @Test
    void jeton_getAvecIdentifiantsEnParametresEtSansAuthorization() throws Exception {
        corpsReponse = "{\"access_token\":\"TOK-123\",\"token_type\":\"Bearer\",\"expires_in\":\"86399\"}";

        IngramClient.AccessTokenResponse rep = client(null).obtenirJeton("client_credentials", "CID", "S E/C");

        assertThat(rep.getAccessToken()).isEqualTo("TOK-123");
        assertThat(derniere.methode).isEqualTo("GET");
        assertThat(derniere.uri).isEqualTo(
                "/oauth/oauth20/token?grant_type=client_credentials&client_id=CID&client_secret=S%20E%2FC");
        assertThat(derniere.enTetes.getFirst("Accept")).isEqualTo("application/json");
        assertThat(derniere.enTetes.getFirst("User-Agent")).isEqualTo("OpenAPI-Generator/1.0.0/java");
        assertThat(derniere.enTetes.getFirst("Accept-Encoding")).isEqualTo("gzip");
        assertThat(derniere.enTetes.containsKey("Authorization")).isFalse();
        assertThat(derniere.enTetes.containsKey("Content-Type")).isFalse();
        assertThat(derniere.corps).isEmpty();
    }

    // ── Recherche catalogue ────────────────────────────────────────────────────

    @Test
    void catalogue_getAvecEnTetesIngramEtParametresDansLOrdreDuSdk() throws Exception {
        corpsReponse = """
                {"recordsFound":250,"pageSize":100,"pageNumber":2,"nextPage":"/resellers/v6/catalog?pageNumber=3",
                 "isMsrpVisible":true,
                 "catalog":[{"description":"Portable","category":"Ordinateurs","subCategory":"Portables",
                   "productType":"P","ingramPartNumber":"IM-1","vendorPartNumber":"VP-1","upcCode":"123",
                   "vendorName":"HP","extraDescription":"Long","authorizedToPurchase":"YES",
                   "links":[{"topic":"x"}],"champInconnu":{"a":1}}]}
                """;

        IngramCatalogue.ProductSearchResponse rep = client("TOK").rechercherCatalogue(
                "CUST", "CORR", "FR", 2, 100, "CID",
                List.of("HP", "Dell"), List.of("mot cle"), "Cat A&B");

        assertThat(derniere.methode).isEqualTo("GET");
        assertThat(derniere.uri).isEqualTo("/resellers/v6/catalog?pageNumber=2&pageSize=100"
                + "&category=Cat%20A%26B&vendor=HP&vendor=Dell&keyword=mot%20cle");
        assertThat(derniere.enTetes.getFirst("Authorization")).isEqualTo("Bearer TOK");
        assertThat(derniere.enTetes.getFirst("IM-CustomerNumber")).isEqualTo("CUST");
        assertThat(derniere.enTetes.getFirst("IM-CorrelationID")).isEqualTo("CORR");
        assertThat(derniere.enTetes.getFirst("IM-CountryCode")).isEqualTo("FR");
        assertThat(derniere.enTetes.getFirst("IM-SenderID")).isEqualTo("CID");
        assertThat(derniere.enTetes.getFirst("Accept")).isEqualTo("application/json");

        assertThat(rep.getRecordsFound()).isEqualTo(250);
        assertThat(rep.getNextPage()).isEqualTo("/resellers/v6/catalog?pageNumber=3");
        assertThat(rep.getCatalog()).hasSize(1);
        IngramCatalogue.CatalogItem item = rep.getCatalog().get(0);
        assertThat(item.getIngramPartNumber()).isEqualTo("IM-1");
        assertThat(item.getDescription()).isEqualTo("Portable");
        assertThat(item.getVendorPartNumber()).isEqualTo("VP-1");
        assertThat(item.getVendorName()).isEqualTo("HP");
        assertThat(item.getCategory()).isEqualTo("Ordinateurs");
        assertThat(item.getSubCategory()).isEqualTo("Portables");
        assertThat(item.getProductType()).isEqualTo("P");
        assertThat(item.getUpcCode()).isEqualTo("123");
        assertThat(item.getExtraDescription()).isEqualTo("Long");
        assertThat(item.getAuthorizedToPurchase()).isEqualTo("YES");
    }

    @Test
    void catalogue_sansFiltresNEnvoieQueLaPagination() throws Exception {
        corpsReponse = "{\"catalog\":[]}";

        IngramCatalogue.ProductSearchResponse rep =
                client("TOK").rechercherCatalogue("CUST", "CORR", "FR", 1, 100, "CID", null, null, null);

        assertThat(derniere.uri).isEqualTo("/resellers/v6/catalog?pageNumber=1&pageSize=100");
        assertThat(rep.getCatalog()).isEmpty();
        assertThat(rep.getRecordsFound()).isNull();
    }

    @Test
    void catalogue_champMalTypeIgnoreSansFaireEchouerLaReponse() throws Exception {
        corpsReponse = """
                {"recordsFound":"beaucoup","catalog":[{"ingramPartNumber":"IM-2","description":{"fr":"objet"}}]}
                """;

        IngramCatalogue.ProductSearchResponse rep =
                client("TOK").rechercherCatalogue("CUST", "CORR", "FR", 1, 100, "CID", null, null, null);

        assertThat(rep.getRecordsFound()).isNull();
        assertThat(rep.getCatalog()).hasSize(1);
        assertThat(rep.getCatalog().get(0).getIngramPartNumber()).isEqualTo("IM-2");
        assertThat(rep.getCatalog().get(0).getDescription()).isNull();
    }

    @Test
    void reponseCompresseeGzipEstDecompressee() throws Exception {
        gzip = true;
        corpsReponse = "{\"recordsFound\":7,\"catalog\":[]}";

        IngramCatalogue.ProductSearchResponse rep =
                client("TOK").rechercherCatalogue("CUST", "CORR", "FR", 1, 100, "CID", null, null, null);

        assertThat(rep.getRecordsFound()).isEqualTo(7);
    }

    // ── Prix et disponibilite ──────────────────────────────────────────────────

    @Test
    void prixEtDisponibilite_postAvecCorpsIdentiqueAuSdk() throws Exception {
        corpsReponse = """
                [{"productStatusCode":"E","productStatusMessage":"ok","ingramPartNumber":"P1",
                  "vendorPartNumber":"VP1","productAuthorized":true,
                  "pricing":{"currencyCode":"EUR","retailPrice":20.0,"customerPrice":12.34},
                  "availability":{"available":true,"totalAvailability":42,"availabilityByWarehouse":[]}},
                 {"productStatusCode":"W","productStatusMessage":"inconnu","vendorPartNumber":"VP2"}]
                """;
        IngramCatalogue.PriceAndAvailabilityRequest corps = new IngramCatalogue.PriceAndAvailabilityRequest(
                List.of(new IngramCatalogue.PriceAndAvailabilityProduct("P1", "1")));

        List<IngramCatalogue.PriceAndAvailability> rep = client("TOK").prixEtDisponibilite(
                false, false, "CUST", "PAYS", "CORREL", corps, false, "CID");

        assertThat(derniere.methode).isEqualTo("POST");
        assertThat(derniere.uri).isEqualTo("/resellers/v6/catalog/priceandavailability"
                + "?includeAvailability=false&includePricing=false&includeProductAttributes=false");
        assertThat(derniere.enTetes.getFirst("Content-Type")).isEqualTo("application/json; charset=utf-8");
        assertThat(derniere.enTetes.getFirst("Authorization")).isEqualTo("Bearer TOK");
        assertThat(derniere.enTetes.getFirst("IM-CustomerNumber")).isEqualTo("CUST");
        assertThat(derniere.enTetes.getFirst("IM-CountryCode")).isEqualTo("PAYS");
        assertThat(derniere.enTetes.getFirst("IM-CorrelationID")).isEqualTo("CORREL");
        assertThat(derniere.enTetes.getFirst("IM-SenderID")).isEqualTo("CID");
        assertThat(derniere.corps).isEqualTo("{\"availabilityByWarehouse\":[],\"products\":[{\"ingramPartNumber\":"
                + "\"P1\",\"quantityRequested\":\"1\",\"additionalAttributes\":[]}],\"additionalAttributes\":[]}");

        assertThat(rep).hasSize(2);
        assertThat(rep.get(0).getIngramPartNumber()).isEqualTo("P1");
        assertThat(rep.get(0).getPricing().getCustomerPrice()).isEqualByComparingTo(new BigDecimal("12.34"));
        assertThat(rep.get(0).getAvailability().getTotalAvailability()).isEqualTo(42);
        assertThat(rep.get(1).getIngramPartNumber()).isNull();
        assertThat(rep.get(1).getProductStatusCode()).isEqualTo("W");
        assertThat(rep.get(1).getProductStatusMessage()).isEqualTo("inconnu");
        assertThat(rep.get(1).getVendorPartNumber()).isEqualTo("VP2");
    }

    // ── Erreurs HTTP ───────────────────────────────────────────────────────────

    @Test
    void erreur401_exceptionAvecCodeCorpsEtMessageAuFormatDuSdk() {
        codeReponse = 401;
        corpsReponse = "{\"errors\":[{\"code\":\"X\"}]}";

        assertThatThrownBy(() -> client("PERIME").rechercherCatalogue(
                "CUST", "CORR", "FR", 1, 100, "CID", null, null, null))
                .isInstanceOfSatisfying(IngramApiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(401);
                    assertThat(e.getResponseBody()).isEqualTo("{\"errors\":[{\"code\":\"X\"}]}");
                    assertThat(e.getResponseHeaders()).containsKey("content-type");
                    assertThat(e.getMessage()).startsWith(String.format(
                            "Message: Unauthorized%nHTTP response code: 401%n"
                                    + "HTTP response body: {\"errors\":[{\"code\":\"X\"}]}%nHTTP response headers: "));
                });
    }

    @Test
    void erreur429_exceptionAvecCode429() {
        codeReponse = 429;
        corpsReponse = "{\"fault\":\"Rate limit quota violation\"}";
        IngramCatalogue.PriceAndAvailabilityRequest corps = new IngramCatalogue.PriceAndAvailabilityRequest(
                List.of(new IngramCatalogue.PriceAndAvailabilityProduct("P1", "1")));

        assertThatThrownBy(() -> client("TOK").prixEtDisponibilite(
                false, false, "CUST", "FR", "CORR", corps, false, "CID"))
                .isInstanceOfSatisfying(IngramApiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(429);
                    assertThat(e.getResponseBody()).contains("Rate limit");
                    assertThat(e.getMessage()).startsWith("Message: Too Many Requests");
                });
    }

    @Test
    void erreurReseau_exceptionCodeZero() {
        IngramClient injoignable = new IngramClient("http://127.0.0.1:1", null,
                Duration.ofSeconds(2), Duration.ofSeconds(2));

        assertThatThrownBy(() -> injoignable.obtenirJeton("client_credentials", "CID", "SEC"))
                .isInstanceOfSatisfying(IngramApiException.class, e -> {
                    assertThat(e.getCode()).isZero();
                    assertThat(e.getResponseBody()).isNull();
                });
    }

    @Test
    void parametreObligatoireManquant_memeMessageQueLeSdk() {
        assertThatThrownBy(() -> client(null).obtenirJeton("client_credentials", null, "SEC"))
                .isInstanceOf(IngramApiException.class)
                .hasMessageStartingWith(
                        "Message: Missing the required parameter 'clientId' when calling getAccesstoken(Async)");
    }

    // ── Commandes et factures ──────────────────────────────────────────────────

    @Test
    void creationCommande_postAvecCorpsIdentiqueAuSdk() throws Exception {
        corpsReponse = "{\"customerOrderNumber\":\"CMD-1\",\"orders\":[{\"ingramOrderNumber\":\"40-12345\"}]}";
        IngramCommandes.OrderCreateRequest req = new IngramCommandes.OrderCreateRequest();
        req.setCustomerOrderNumber("CMD-1");
        req.setAcceptBackOrder(true);
        req.setNotes("n");
        IngramCommandes.ShipToInfoRequest st = new IngramCommandes.ShipToInfoRequest();
        st.setCompanyName("Soc");
        st.setName1("Soc");
        st.setContact("Ct");
        st.setAddressLine1("1 rue");
        st.setAddressLine2("bis");
        st.setCity("Paris");
        st.setPostalCode("75001");
        st.setCountryCode("FR");
        st.setPhoneNumber("01");
        req.setShipToInfo(st);
        IngramCommandes.OrderLineRequest l = new IngramCommandes.OrderLineRequest();
        l.setCustomerLineNumber("1");
        l.setIngramPartNumber("P1");
        l.setQuantity(2);
        l.setUnitPrice(new BigDecimal("12.50"));
        req.setLines(List.of(l));

        IngramCommandes.OrderCreateResponse rep = client("TOK").creerCommande("CUST", "FR", "CORR", req, "CID");

        assertThat(derniere.methode).isEqualTo("POST");
        assertThat(derniere.uri).isEqualTo("/resellers/v6/orders");
        assertThat(derniere.enTetes.getFirst("IM-SenderID")).isEqualTo("CID");
        assertThat(derniere.enTetes.getFirst("IM-CountryCode")).isEqualTo("FR");
        assertThat(derniere.enTetes.getFirst("IM-CorrelationID")).isEqualTo("CORR");
        assertThat(derniere.corps).isEqualTo("{\"customerOrderNumber\":\"CMD-1\",\"notes\":\"n\",\"acceptBackOrder\":true,"
                + "\"shipToInfo\":{\"contact\":\"Ct\",\"companyName\":\"Soc\",\"name1\":\"Soc\",\"addressLine1\":\"1 rue\","
                + "\"addressLine2\":\"bis\",\"city\":\"Paris\",\"postalCode\":\"75001\",\"countryCode\":\"FR\","
                + "\"phoneNumber\":\"01\"},\"lines\":[{\"customerLineNumber\":\"1\",\"ingramPartNumber\":\"P1\","
                + "\"quantity\":2,\"unitPrice\":12.50,\"additionalAttributes\":[],\"warrantyInfo\":[],"
                + "\"endUserInfo\":[]}],\"additionalAttributes\":[]}");
        assertThat(rep.getOrders().get(0).getIngramOrderNumber()).isEqualTo("40-12345");
    }

    @Test
    void detailEtRechercheCommande_cheminsEtParametresDuSdk() throws Exception {
        corpsReponse = """
                {"ingramOrderNumber":"ORD 1","orderStatus":"Shipped","orderTotal":120.5,"freightCharges":9.9,
                 "shipToInfo":{"companyName":"Soc","city":"Paris"},
                 "lines":[{"ingramPartNumber":"P1","quantityOrdered":2,"unitPrice":10.0,"extendedPrice":20.0}],
                 "miscellaneousCharges":[{"chargeLineReference":"FRT","chargeAmount":"9.90"}]}
                """;

        IngramCommandes.OrderDetail detail = client("TOK").detailCommande("ORD 1", "CUST", "FR", "CORR", "CID");

        assertThat(derniere.uri).isEqualTo("/resellers/v6.1/orders/ORD%201");
        assertThat(derniere.enTetes.getFirst("IM-SenderID")).isEqualTo("CID");
        assertThat(detail.getOrderStatus()).isEqualTo("Shipped");
        assertThat(detail.getOrderTotal()).isEqualTo(120.5);
        assertThat(detail.getShipToInfo().getCity()).isEqualTo("Paris");
        assertThat(detail.getLines().get(0).getQuantityOrdered()).isEqualTo(2);
        assertThat(detail.getMiscellaneousCharges().get(0).getChargeAmount()).isEqualTo("9.90");

        corpsReponse = "{\"orders\":[{\"ingramOrderNumber\":\"40-9\"}]}";
        IngramCommandes.OrderSearchResponse recherche =
                client("TOK").rechercherCommandes("CUST", "FR", "CORR", "CID", "CMD-1", 10, 1);

        assertThat(derniere.uri).isEqualTo("/resellers/v6/orders/search?customerOrderNumber=CMD-1&pageSize=10&pageNumber=1");
        assertThat(recherche.getOrders().get(0).getIngramOrderNumber()).isEqualTo("40-9");
    }

    @Test
    void factures_enTeteImApplicationIdEtParametresDuSdk() throws Exception {
        corpsReponse = """
                {"recordsFound":1,"invoices":[{"invoiceNumber":"INV1","invoiceStatus":"Open",
                  "invoiceDate":"2026-11-02","invoicedAmountDue":119.99,"invoiceAmountInclTax":119.99}]}
                """;

        IngramFactures.InvoiceSearchResponse rep = client("TOK").rechercherFactures(
                "CID", "CUST", "FR", "CORR", null, "CMD-1", 50, 1);

        assertThat(derniere.methode).isEqualTo("GET");
        assertThat(derniere.uri).isEqualTo("/resellers/v6/invoices?customerOrderNumber=CMD-1&pageSize=50&pageNumber=1");
        assertThat(derniere.enTetes.getFirst("IM-ApplicationID")).isEqualTo("CID");
        assertThat(derniere.enTetes.containsKey("IM-SenderID")).isFalse();
        assertThat(rep.getInvoices().get(0).getInvoicedAmountDue()).isEqualByComparingTo("119.99");

        client("TOK").rechercherFactures("CID", "CUST", "FR", "CORR", "ING-9", null, 50, 1);
        assertThat(derniere.uri).isEqualTo("/resellers/v6/invoices?orderNumber=ING-9&pageSize=50&pageNumber=1");

        corpsReponse = "{\"notes\":\"n\",\"summary\":{\"totals\":{\"netInvoiceAmount\":100.0,"
                + "\"totalTaxAmount\":20.0,\"invoicedAmountDue\":120.0}}}";
        IngramFactures.InvoiceDetail detail =
                client("TOK").detailFacture("INV 1", "CUST", "FR", "CORR", "CID", false);

        assertThat(derniere.uri).isEqualTo("/resellers/v6.1/invoices/INV%201?includeSerialNumbers=false");
        assertThat(derniere.enTetes.getFirst("IM-ApplicationID")).isEqualTo("CID");
        assertThat(detail.getSummary().getTotals().getNetInvoiceAmount()).isEqualTo(100.0);
        assertThat(detail.getNotes()).isEqualTo("n");
    }
}
