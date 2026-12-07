package com.logicielpourtous.site.features.supplier.ingram;

import java.util.List;
import java.util.Map;

/**
 * Erreur d'appel a l'API Ingram Micro.
 *
 * <p>Reprend volontairement la forme de l'exception de l'ancien SDK officiel (code HTTP,
 * corps et en-tetes de la reponse, format de {@link #getMessage()}) : les messages journalises
 * et ceux affiches a l'utilisateur (« Erreur HTTP 401 : ... ») restent donc identiques.
 * Le code vaut 0 quand aucune reponse HTTP n'a ete recue (erreur reseau, jeton vide...).
 */
public class IngramApiException extends Exception {

    private final int code;
    private final transient Map<String, List<String>> responseHeaders;
    private final String responseBody;

    public IngramApiException(String message) {
        super(message);
        this.code = 0;
        this.responseHeaders = null;
        this.responseBody = null;
    }

    public IngramApiException(Throwable cause) {
        super(cause);
        this.code = 0;
        this.responseHeaders = null;
        this.responseBody = null;
    }

    public IngramApiException(String message, int code,
                              Map<String, List<String>> responseHeaders, String responseBody) {
        super(message);
        this.code = code;
        this.responseHeaders = responseHeaders;
        this.responseBody = responseBody;
    }

    public int getCode() {
        return code;
    }

    public Map<String, List<String>> getResponseHeaders() {
        return responseHeaders;
    }

    public String getResponseBody() {
        return responseBody;
    }

    /** Meme format que l'ancien SDK (message, code, corps, en-tetes). */
    @Override
    public String getMessage() {
        return String.format("Message: %s%nHTTP response code: %s%nHTTP response body: %s%nHTTP response headers: %s",
                super.getMessage(), getCode(), getResponseBody(), getResponseHeaders());
    }
}
