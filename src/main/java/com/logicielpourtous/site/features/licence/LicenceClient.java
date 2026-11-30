package com.logicielpourtous.site.features.licence;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.logicielpourtous.site.features.commun.ReessaiRetryAfter;

/**
 * Client HTTP sortant vers le MAITRE, utilise par un serveur {@code PARTNER} deja enrole pour
 * generer un jeton d'installation CLIENT ({@code POST /api/licence/jetons}, Task 4), et par {@code
 * LicenceDecouverteScheduler} (Task 6) pour sonder les nouveaux clients enroles ({@code GET
 * /api/licence/nouveaux-serveurs}) et leur pousser un code local ({@code POST
 * /api/licence/code-partenaire}). DISTINCT de
 * {@code features.sync.RestSyncClient} : URL (propriete) et en-tete d'authentification differents,
 * usage different (generation de jeton, pas de synchronisation de donnees metier) — volontairement
 * pas fusionne ni rendu dependant l'un de l'autre.
 *
 * <p>Actif uniquement si {@code app.licence.master-url} est configure (meme garde que {@link
 * LicenceBootstrap}) : une instance {@code MASTER} n'a besoin d'aucune config {@code app.licence.*}
 * et ce bean n'existe alors meme pas.
 *
 * <p>Authentifie par {@link EtatLicenceLocale#getCleApiLicence()}, LU EN BASE a chaque appel plutot
 * qu'injecte au constructeur : contrairement a {@code app.sync.api-key} (propriete statique), cette
 * cle n'existe qu'une fois l'auto-enrolement de {@link LicenceBootstrap} termine, et n'est donc pas
 * disponible a la construction de ce bean (cree au demarrage, avant tout enrolement).
 *
 * <p>(De)serialisation JSON explicite via l'{@link ObjectMapper} de l'application (corps en {@code
 * String}), meme discipline que {@code RestSyncClient} — pas les convertisseurs implicites de
 * {@code RestClient}, dont le format exact ne doit pas dependre de la bibliotheque Jackson choisie
 * par defaut.
 */
@Component
@ConditionalOnProperty(name = "app.licence.master-url")
public class LicenceClient implements com.logicielpourtous.site.features.commun.AiguillageMaitre {

    private static final String JETONS_PATH = "/api/licence/jetons";
    private static final String NOUVEAUX_SERVEURS_PATH = "/api/licence/nouveaux-serveurs";
    private static final String CODE_PARTENAIRE_PATH = "/api/licence/code-partenaire";
    private static final String AIGUILLAGE_PATH = "/api/licence/aiguillage";
    private static final String ADMINISTRATEURS_PATH = "/api/licence/administrateurs";

    private static final Logger log = LoggerFactory.getLogger(LicenceClient.class);

    /** Delai (connexion, pool, lecture) de l'appel d'aiguillage, fait pendant la requete de l'utilisateur. */
    private static final java.time.Duration DELAI_AIGUILLAGE = java.time.Duration.ofSeconds(3);

    private final RestClient restClient;
    private final RestClient restClientAiguillage;
    private final EtatLicenceLocaleRepository etatLicenceLocaleRepository;
    private final ObjectMapper objectMapper;
    private final ReessaiRetryAfter reessai;

    @Autowired
    public LicenceClient(@Value("${app.licence.master-url}") String masterUrl,
                         EtatLicenceLocaleRepository etatLicenceLocaleRepository,
                         ObjectMapper objectMapper) {
        this(masterUrl, etatLicenceLocaleRepository, objectMapper, ReessaiRetryAfter.PAR_DEFAUT);
    }

    /** Constructeur de test : attente injectable (503 + Retry-After du maitre). */
    public LicenceClient(String masterUrl, EtatLicenceLocaleRepository etatLicenceLocaleRepository,
                         ObjectMapper objectMapper, ReessaiRetryAfter reessai) {
        this.reessai = reessai;
        this.restClient = RestClient.builder().requestFactory(ReessaiRetryAfter.fabriqueRequetes()).baseUrl(masterUrl).build();
        this.restClientAiguillage = RestClient.builder()
                .requestFactory(ReessaiRetryAfter.fabriqueRequetes(DELAI_AIGUILLAGE)).baseUrl(masterUrl).build();
        this.etatLicenceLocaleRepository = etatLicenceLocaleRepository;
        this.objectMapper = objectMapper;
    }

    /** Jeton d'installation CLIENT genere par le maitre, a usage unique, pour le client vise. */
    public record JetonGenere(String jeton, Instant expireA) {}

    /**
     * Demande au maitre de generer un jeton d'installation pour {@code customerId}. L'appelant
     * (cote maitre) est resolu depuis la cle API presentee ici, jamais depuis le corps de la requete
     * — voir {@code LicenceEnrolementController#jetons}.
     */
    public JetonGenere genererJeton(Long customerId) {
        String corps = write(new LicenceEnrolementController.JetonRequest(customerId));
        String reponse = restClient.post()
                .uri(JETONS_PATH)
                .header(LicenceApiKeyAuthFilter.HEADER, requireCleApi())
                .contentType(MediaType.APPLICATION_JSON)
                .body(corps)
                .retrieve()
                .body(String.class);
        Map<String, String> champs = read(reponse, new TypeReference<Map<String, String>>() {});
        return new JetonGenere(champs.get("jeton"), Instant.parse(champs.get("expireA")));
    }

    /**
     * Sonde le maitre pour les {@link LicenceServeur} {@code CLIENT} de SON PROPRE compte (resolu
     * cote maitre depuis la cle API presentee ici) pas encore notifies : nouvelles installations
     * jamais vues, ou revocations pas encore propagees — voir {@code
     * LicenceEnrolementController#nouveauxServeurs}. Utilise par {@code LicenceDecouverteScheduler}
     * (Task 6), un {@code GET} sans corps (meme discipline de (de)serialisation explicite que {@link
     * #genererJeton} pour la reponse).
     */
    public List<LicenceEnrolementController.NouveauServeurDto> listerNouveauxServeurs() {
        String cle = requireCleApi();
        String reponse = reessai.executer(() -> restClient.get()
                .uri(NOUVEAUX_SERVEURS_PATH)
                .header(LicenceApiKeyAuthFilter.HEADER, cle)
                .retrieve()
                .body(String.class));
        return read(reponse, new TypeReference<List<LicenceEnrolementController.NouveauServeurDto>>() {});
    }

    /**
     * Pousse au maitre le code local (code d'enrolement du {@code SecondaryServer} materialise par
     * ce {@code PARTNER} pour {@code identifiantInstallationStable}) : le maitre le conserve pour le
     * renvoyer au client concerne a son prochain {@code /enregistrer} — voir {@code
     * LicenceEnrolementController#codePartenaire}. Utilise par {@code LicenceDecouverteScheduler}
     * (Task 6), reponse sans corps.
     */
    public void pousserCodePartenaire(String identifiantInstallationStable, String codeLocal) {
        String corps = write(new LicenceEnrolementController.CodePartenaireRequest(identifiantInstallationStable, codeLocal));
        String cle = requireCleApi();
        // Rejouable : le maitre ecrase simplement le code conserve (idempotent), et un 503
        // (maintenance) signifie que la requete n'a pas ete traitee.
        reessai.executer(() -> restClient.post()
                .uri(CODE_PARTENAIRE_PATH)
                .header(LicenceApiKeyAuthFilter.HEADER, cle)
                .contentType(MediaType.APPLICATION_JSON)
                .body(corps)
                .retrieve()
                .toBodilessEntity());
    }

    /**
     * Aiguillage de la connexion unique : demande au maitre ou habite l'identite portee par ce jeton d'identite (le
     * maitre le valide). Authentifie par la cle de licence du serveur. Le jeton est un secret : il n'est ni journalise
     * ni reporte dans une exception. Pas de rejeu automatique (l'utilisateur est devant son ecran, la requete porte
     * un jeton a usage court).
     */
    @Override
    public List<Destination> aiguiller(String idToken) {
        String corps = write(new AiguillageController.Requete(idToken));
        String cle = requireCleApi();
        String reponse = restClientAiguillage.post()
                .uri(AIGUILLAGE_PATH)
                .header(LicenceApiKeyAuthFilter.HEADER, cle)
                .contentType(MediaType.APPLICATION_JSON)
                .body(corps)
                .retrieve()
                .body(String.class);
        AiguillageController.Reponse lue = read(reponse, new TypeReference<AiguillageController.Reponse>() {});
        if (lue == null || lue.serveurs() == null) {
            return List.of();
        }
        return lue.serveurs().stream()
                .map(d -> new Destination(d.societeId(), d.nomSociete(), d.urlPublique()))
                .toList();
    }

    /** Liste des administrateurs federes lue sur le Maitre (contenu brut, valide ensuite par l'appelant). */
    public record AdministrateursLus(long version, List<String> administrateurs) {
        public AdministrateursLus {
            administrateurs = administrateurs == null ? null
                    : java.util.Collections.unmodifiableList(new java.util.ArrayList<>(administrateurs));
        }
    }

    /**
     * Lit la liste des administrateurs federes du compte de licence de CE serveur ({@code GET
     * /api/licence/administrateurs}, meme client HTTP et meme cle API que {@link #listerNouveauxServeurs}).
     * Echec ferme : vide pour tout echec (pas de cle, Maitre injoignable, statut autre que 200, contenu qui n'est
     * pas exactement {@code {"version": entier, "administrateurs": [chaines]}}). Ni la cle ni le contenu ne sont
     * journalises.
     */
    public Optional<AdministrateursLus> lireAdministrateurs() {
        try {
            String cle = requireCleApi();
            ResponseEntity<String> reponse = reessai.executer(() -> restClient.get()
                    .uri(ADMINISTRATEURS_PATH)
                    .header(LicenceApiKeyAuthFilter.HEADER, cle)
                    .retrieve()
                    .toEntity(String.class));
            if (reponse == null || reponse.getStatusCode().value() != 200) {
                log.warn("Administrateurs fédérés : réponse inattendue du Maître ({})",
                        reponse == null ? "aucune" : reponse.getStatusCode().value());
                return Optional.empty();
            }
            Optional<AdministrateursLus> lus = lireListe(reponse.getBody());
            if (lus.isEmpty()) {
                log.warn("Administrateurs fédérés : contenu invalide reçu du Maître");
            }
            return lus;
        } catch (RuntimeException e) {
            log.warn("Administrateurs fédérés : lecture impossible auprès du Maître ({})", e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private Optional<AdministrateursLus> lireListe(String json) {
        JsonNode racine;
        try {
            racine = objectMapper.readTree(json == null ? "" : json);
        } catch (JsonProcessingException e) {
            return Optional.empty();
        }
        if (racine == null || !racine.isObject()) {
            return Optional.empty();
        }
        JsonNode version = racine.get("version");
        JsonNode liste = racine.get("administrateurs");
        if (version == null || !version.isIntegralNumber() || !version.canConvertToLong()
                || liste == null || !liste.isArray()) {
            return Optional.empty();
        }
        List<String> emails = new java.util.ArrayList<>(liste.size());
        for (JsonNode element : liste) {
            if (!element.isTextual()) {
                return Optional.empty();
            }
            emails.add(element.textValue());
        }
        return Optional.of(new AdministrateursLus(version.longValue(), emails));
    }

    private String requireCleApi() {
        String cle = etatLicenceLocaleRepository.findAll().stream()
                .findFirst()
                .map(EtatLicenceLocale::getCleApiLicence)
                .orElse(null);
        if (cle == null || cle.isBlank()) {
            throw new IllegalStateException("Aucune cle API licence disponible : cette installation "
                    + "n'est pas (encore) enrolee auprès du maitre");
        }
        return cle;
    }

    private String write(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Serialisation JSON impossible", e);
        }
    }

    private <T> T read(String json, TypeReference<T> type) {
        try {
            return objectMapper.readValue(json == null ? "null" : json, type);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Reponse JSON du maitre illisible", e);
        }
    }
}
