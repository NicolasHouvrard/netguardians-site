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
import org.springframework.web.client.RestClientResponseException;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.logicielpourtous.site.features.commun.CreationComptesMaitre;
import com.logicielpourtous.site.features.commun.DemandeCreation;
import com.logicielpourtous.site.features.commun.ReessaiRetryAfter;
import com.logicielpourtous.site.features.commun.ResultatCreation;

/**
 * Client HTTP sortant vers le MAITRE, utilise par un serveur {@code PARTNER} deja enrole pour
 * generer un jeton d'installation CLIENT ({@code POST /api/licence/jetons}, Task 4), et par {@code
 * LicenceDecouverteScheduler} (Task 6) pour sonder les nouveaux clients enroles ({@code GET
 * /api/licence/nouveaux-serveurs}) et leur pousser un code local ({@code POST
 * /api/licence/code-partenaire}).
 *
 * <p>Actif uniquement si {@code app.licence.master-url} est configure (meme garde que {@link
 * LicenceBootstrap}) : une instance {@code MASTER} n'a besoin d'aucune config {@code app.licence.*}
 * et ce bean n'existe alors meme pas.
 *
 * <p>Authentifie par {@link EtatLicenceLocale#getCleApiLicence()}, LU EN BASE a chaque appel plutot
 * qu'injecte au constructeur : contrairement a une propriete statique, cette
 * cle n'existe qu'une fois l'auto-enrolement de {@link LicenceBootstrap} termine, et n'est donc pas
 * disponible a la construction de ce bean (cree au demarrage, avant tout enrolement).
 *
 * <p>(De)serialisation JSON explicite via l'{@link ObjectMapper} de l'application (corps en {@code
 * String}), pas les convertisseurs implicites de
 * {@code RestClient}, dont le format exact ne doit pas dependre de la bibliotheque Jackson choisie
 * par defaut.
 */
@Component
@ConditionalOnProperty(name = "app.licence.master-url")
public class LicenceClient implements com.logicielpourtous.site.features.commun.AiguillageMaitre, CreationComptesMaitre {

    private static final String JETONS_PATH = "/api/licence/jetons";
    private static final String NOUVEAUX_SERVEURS_PATH = "/api/licence/nouveaux-serveurs";
    private static final String CODE_PARTENAIRE_PATH = "/api/licence/code-partenaire";
    private static final String AIGUILLAGE_PATH = "/api/licence/aiguillage";
    private static final String ADMINISTRATEURS_PATH = "/api/licence/administrateurs";
    private static final String COMPTES_PATH = "/api/licence/comptes";
    private static final String PARTENAIRE_PRINCIPAL_PATH = "/api/licence/partenaire-principal";
    private static final String DEMANDES_SERVEUR_PATH = "/api/licence/demandes-serveur";

    private static final Logger log = LoggerFactory.getLogger(LicenceClient.class);

    /** Delai (connexion, pool, lecture) de l'appel d'aiguillage, fait pendant la requete de l'utilisateur. */
    private static final java.time.Duration DELAI_AIGUILLAGE = java.time.Duration.ofSeconds(3);
    /**
     * Delai (connexion, pool, lecture) des appels de creation de compte : la demande est faite pendant la requete de
     * l'utilisateur, et le Maitre ecrit dans l'annuaire et envoie un courriel avant de repondre.
     */
    private static final java.time.Duration DELAI_COMPTES = java.time.Duration.ofSeconds(20);

    private final RestClient restClient;
    private final RestClient restClientAiguillage;
    private final RestClient restClientComptes;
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
        this.restClientComptes = RestClient.builder()
                .requestFactory(ReessaiRetryAfter.fabriqueRequetes(DELAI_COMPTES)).baseUrl(masterUrl).build();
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

    /**
     * Partenaire principal lu sur le Maitre : SIREN ({@code null} = aucun designe), raison sociale et e-mail (chacun
     * {@code null} si non renseigne) ; contenu brut, valide ensuite par l'appelant.
     */
    public record PartenairePrincipalLu(String siren, String raisonSociale, String email) {}

    /**
     * Lit le partenaire principal designe par le Maitre pour CE serveur ({@code GET /api/licence/partenaire-principal},
     * meme client HTTP et meme cle API que {@link #lireAdministrateurs}). Echec ferme : vide pour tout echec (pas de cle,
     * Maitre injoignable, statut autre que 200, contenu qui n'est pas exactement un objet avec une cle {@code siren}
     * texte ou {@code null}, et des cles {@code raisonSociale} et {@code email} absentes, nulles ou texte). Ni la cle ni le contenu ne sont journalises.
     */
    public Optional<PartenairePrincipalLu> lirePartenairePrincipal() {
        try {
            String cle = requireCleApi();
            ResponseEntity<String> reponse = reessai.executer(() -> restClient.get()
                    .uri(PARTENAIRE_PRINCIPAL_PATH)
                    .header(LicenceApiKeyAuthFilter.HEADER, cle)
                    .retrieve()
                    .toEntity(String.class));
            if (reponse == null || reponse.getStatusCode().value() != 200) {
                log.warn("Partenaire principal : réponse inattendue du Maître ({})",
                        reponse == null ? "aucune" : reponse.getStatusCode().value());
                return Optional.empty();
            }
            JsonNode racine = objet(reponse.getBody());
            JsonNode siren = racine == null ? null : racine.get("siren");
            if (siren == null || !(siren.isNull() || siren.isTextual())) {
                log.warn("Partenaire principal : contenu invalide reçu du Maître");
                return Optional.empty();
            }
            // Raison sociale et e-mail : absents (Maitre plus ancien) ou null = non renseignes ; un autre type = invalide.
            JsonNode raisonSociale = racine.get("raisonSociale");
            JsonNode email = racine.get("email");
            if (!texteOuNullOuAbsent(raisonSociale) || !texteOuNullOuAbsent(email)) {
                log.warn("Partenaire principal : contenu invalide reçu du Maître");
                return Optional.empty();
            }
            return Optional.of(new PartenairePrincipalLu(
                    siren.isNull() ? null : siren.textValue(),
                    raisonSociale == null || raisonSociale.isNull() ? null : raisonSociale.textValue(),
                    email == null || email.isNull() ? null : email.textValue()));
        } catch (RuntimeException e) {
            log.warn("Partenaire principal : lecture impossible auprès du Maître ({})", e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    /** Issue de l'envoi d'une demande de nouveau serveur au Maitre. */
    public enum ResultatDemandeServeur { ENVOYEE, LIMITE_ATTEINTE, REFUSEE, CLE_NON_ACCEPTEE, INDISPONIBLE }

    /**
     * Signale au Maitre qu'un nouveau serveur est souhaite ({@code POST /api/licence/demandes-serveur}, meme cle API que les
     * autres appels ; le serveur demandeur est deduit de la cle cote Maitre, jamais du corps). Jamais rejouee
     * automatiquement. 200 = {@link ResultatDemandeServeur#ENVOYEE}, 429 = {@code LIMITE_ATTEINTE}, 400 ou 403 =
     * {@code REFUSEE}, 401 = {@code CLE_NON_ACCEPTEE} (cle revoquee ou inconnue du Maitre), tout autre echec (pas de cle, Maitre injoignable, 5xx) = {@code INDISPONIBLE}. Ni la cle ni le
     * contenu ne sont journalises.
     */
    public ResultatDemandeServeur envoyerDemandeServeur(String siren, String raisonSociale, String email, String motif) {
        try {
            String cle = requireCleApi();
            Map<String, Object> champs = new java.util.LinkedHashMap<>();
            champs.put("siren", siren);
            champs.put("raisonSociale", raisonSociale);
            champs.put("email", email);
            champs.put("motif", motif);
            ResponseEntity<String> reponse = restClientComptes.post()
                    .uri(DEMANDES_SERVEUR_PATH)
                    .header(LicenceApiKeyAuthFilter.HEADER, cle)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(write(champs))
                    .retrieve()
                    .toEntity(String.class);
            if (reponse != null && reponse.getStatusCode().value() == 200) {
                return ResultatDemandeServeur.ENVOYEE;
            }
            log.warn("Demande de serveur : réponse inattendue du Maître ({})",
                    reponse == null ? "aucune" : reponse.getStatusCode().value());
            return ResultatDemandeServeur.INDISPONIBLE;
        } catch (RestClientResponseException e) {
            int code = e.getStatusCode().value();
            log.warn("Demande de serveur : refusée ou en échec côté Maître ({})", code);
            if (code == 429) {
                return ResultatDemandeServeur.LIMITE_ATTEINTE;
            }
            if (code == 401) {
                return ResultatDemandeServeur.CLE_NON_ACCEPTEE;
            }
            return code == 400 || code == 403 ? ResultatDemandeServeur.REFUSEE : ResultatDemandeServeur.INDISPONIBLE;
        } catch (RuntimeException e) {
            log.warn("Demande de serveur : appel impossible auprès du Maître ({})", e.getClass().getSimpleName());
            return ResultatDemandeServeur.INDISPONIBLE;
        }
    }

    private static boolean texteOuNullOuAbsent(JsonNode noeud) {
        return noeud == null || noeud.isNull() || noeud.isTextual();
    }

    /**
     * Demande la creation d'un compte au Maitre ({@code POST /api/licence/comptes}, meme cle API que {@link
     * #lireAdministrateurs}), avec un delai borne ({@link #DELAI_COMPTES}). Jamais rejouee automatiquement : la personne
     * qui a lance la demande peut la relancer (le Maitre traite une demande repetee sans doublon). Echec ferme : vide pour
     * tout echec (pas de cle, Maitre injoignable, statut autre que 200, contenu inexploitable). Ni la cle ni le contenu
     * ne sont journalises.
     */
    @Override
    public Optional<ResultatCreation> demanderCreationCompte(DemandeCreation demande) {
        if (demande == null) {
            return Optional.empty();
        }
        try {
            String cle = requireCleApi();
            Map<String, Object> champs = new java.util.LinkedHashMap<>();
            champs.put("email", demande.email());
            if (demande.nom() != null) {
                champs.put("nom", demande.nom());
            }
            champs.put("societeId", demande.societeIdServeur());
            champs.put("role", demande.role());
            if (demande.nomSociete() != null) {
                champs.put("nomSociete", demande.nomSociete());
            }
            String corps = write(champs);
            ResponseEntity<String> reponse = restClientComptes.post()
                    .uri(COMPTES_PATH)
                    .header(LicenceApiKeyAuthFilter.HEADER, cle)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(corps)
                    .retrieve()
                    .toEntity(String.class);
            if (reponse == null || reponse.getStatusCode().value() != 200) {
                log.warn("Création de compte : réponse inattendue du Maître ({})",
                        reponse == null ? "aucune" : reponse.getStatusCode().value());
                return Optional.empty();
            }
            Optional<ResultatCreation> lu = lireResultat(reponse.getBody());
            if (lu.isEmpty()) {
                log.warn("Création de compte : contenu invalide reçu du Maître");
            }
            return lu;
        } catch (RestClientResponseException e) {
            log.warn("Création de compte : demande non traitée par le Maître ({})", e.getStatusCode().value());
            return Optional.empty();
        } catch (RuntimeException e) {
            log.warn("Création de compte : appel impossible auprès du Maître ({})", e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    /**
     * Lit l'etat du rattachement {@code rattachementId} de ce serveur ({@code GET /api/licence/comptes/{id}}, meme
     * delai borne que {@link #demanderCreationCompte}, sans rejeu : la lecture periodique repassera). 404 =
     * {@link EtatRattachement#INCONNU}, 403 = {@link EtatRattachement#NON_AUTORISE}, tout autre echec (Maitre
     * injoignable, 429, 503, contenu inexploitable) = {@link EtatRattachement#INDISPONIBLE}.
     */
    @Override
    public EtatRattachement statutCreation(Long rattachementId) {
        if (rattachementId == null || rattachementId <= 0) {
            throw new IllegalArgumentException("Identifiant de rattachement invalide.");
        }
        try {
            String cle = requireCleApi();
            ResponseEntity<String> reponse = restClientComptes.get()
                    .uri(COMPTES_PATH + "/{id}", rattachementId)
                    .header(LicenceApiKeyAuthFilter.HEADER, cle)
                    .retrieve()
                    .toEntity(String.class);
            if (reponse == null || reponse.getStatusCode().value() != 200) {
                log.warn("Rattachement : réponse inattendue du Maître ({})",
                        reponse == null ? "aucune" : reponse.getStatusCode().value());
                return EtatRattachement.INDISPONIBLE;
            }
            Optional<EtatRattachement> etat = lireEtat(reponse.getBody());
            if (etat.isEmpty()) {
                log.warn("Rattachement : contenu invalide reçu du Maître");
            }
            return etat.orElse(EtatRattachement.INDISPONIBLE);
        } catch (RestClientResponseException e) {
            int statut = e.getStatusCode().value();
            if (statut == 404) {
                return EtatRattachement.INCONNU;
            }
            log.warn("Rattachement : lecture non traitée par le Maître ({})", statut);
            return statut == 403 ? EtatRattachement.NON_AUTORISE : EtatRattachement.INDISPONIBLE;
        } catch (RuntimeException e) {
            log.warn("Rattachement : lecture impossible auprès du Maître ({})", e.getClass().getSimpleName());
            return EtatRattachement.INDISPONIBLE;
        }
    }

    /** Etats que le Maitre peut renvoyer ; les autres valeurs de {@link EtatRattachement} sont propres au client. */
    private static final java.util.Set<EtatRattachement> ETATS_DU_MAITRE = java.util.EnumSet.of(
            EtatRattachement.EN_ATTENTE_ACCEPTATION, EtatRattachement.EN_ATTENTE_ACTIVATION, EtatRattachement.ACTIF,
            EtatRattachement.REFUSE, EtatRattachement.EXPIRE, EtatRattachement.SUSPENDU);

    /** Exactement {@code {"statut": <etat du Maitre>}} (autres champs ignores) ; vide sinon. */
    private Optional<EtatRattachement> lireEtat(String json) {
        JsonNode racine = objet(json);
        JsonNode statut = racine == null ? null : racine.get("statut");
        if (statut == null || !statut.isTextual()) {
            return Optional.empty();
        }
        return ETATS_DU_MAITRE.stream().filter(e -> e.name().equals(statut.textValue())).findFirst();
    }

    /**
     * {@code {"statut": <statut>, "rattachementId": <entier positif, facultatif>}} (autres champs ignores) ; vide pour
     * tout ecart. {@code ACCEPTATION_DEMANDEE} exige l'identifiant ; {@code REFUSEE} n'en porte jamais.
     */
    private Optional<ResultatCreation> lireResultat(String json) {
        JsonNode racine = objet(json);
        JsonNode statut = racine == null ? null : racine.get("statut");
        if (statut == null || !statut.isTextual()) {
            return Optional.empty();
        }
        Optional<ResultatCreation.Statut> lu = java.util.Arrays.stream(ResultatCreation.Statut.values())
                .filter(s -> s.name().equals(statut.textValue())).findFirst();
        if (lu.isEmpty()) {
            return Optional.empty();
        }
        if (lu.get() == ResultatCreation.Statut.REFUSEE) {
            return Optional.of(ResultatCreation.refusee());
        }
        JsonNode id = racine.get("rattachementId");
        Long rattachementId = null;
        if (id != null && !id.isNull()) {
            if (!id.isIntegralNumber() || !id.canConvertToLong() || id.longValue() <= 0) {
                return Optional.empty();
            }
            rattachementId = id.longValue();
        }
        if (lu.get() == ResultatCreation.Statut.ACCEPTATION_DEMANDEE && rattachementId == null) {
            return Optional.empty();
        }
        return Optional.of(new ResultatCreation(lu.get(), rattachementId));
    }

    /** Objet JSON, ou {@code null} si le contenu n'en est pas un. */
    private JsonNode objet(String json) {
        try {
            JsonNode racine = objectMapper.readTree(json == null ? "" : json);
            return racine != null && racine.isObject() ? racine : null;
        } catch (JsonProcessingException e) {
            return null;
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
