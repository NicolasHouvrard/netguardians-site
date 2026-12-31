package com.logicielpourtous.site.features.licence;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Conditional;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.logicielpourtous.site.features.commun.ChiffrementSecrets;
import com.logicielpourtous.site.features.commun.SurMaitre;

/**
 * Reglages de l'annuaire lldap du Maitre : la valeur en base prime, sinon la variable d'environnement historique
 * ({@code app.lldap.*}), sinon vide. Le mot de passe de service est chiffre en base ({@link ChiffrementSecrets}) et
 * n'apparait dans aucun message d'erreur ni {@code toString} ; un mot de passe illisible est traite comme absent.
 * <p>
 * Un instantane est mis en cache, invalide APRES le commit de chaque ecriture et protege par un compteur de generation ;
 * {@link #version()} change a chaque ecriture. Les ecritures sont serialisees par un verrou pessimiste sur la ligne
 * unique (version strictement croissante).
 */
@Service
@Conditional(SurMaitre.class)
class ConfigurationLldap {

    private static final Logger LOG = LoggerFactory.getLogger(ConfigurationLldap.class);

    static final String P_URL = "app.lldap.url";
    static final String P_UTILISATEUR = "app.lldap.service-user";
    static final String P_MOT_DE_PASSE = "app.lldap.service-password";

    private static final int MAX_ADRESSE = 300;
    private static final int MAX_IDENTIFIANT = 200;
    private static final int MAX_MOT_DE_PASSE = 500;

    /** Valeurs effectives ; le mot de passe y est en clair, d'ou le toString neutre. */
    record Effectif(String url, String utilisateur, String motDePasse) {

        @Override
        public String toString() {
            return "Effectif[lldap]";
        }
    }

    /** Valeurs BRUTES de la base (sans le mot de passe : seulement s'il est defini) ; vide = pas de valeur en base. */
    record ReglagesEnBase(String url, String utilisateur, boolean motDePasseDefini, long version, String modifiePar,
            Instant modifieA) {
    }

    /**
     * Valeurs saisies, champ par champ : {@code null} = inchange, chaine vide = efface la valeur en base. Le mot de
     * passe est en ecriture seule : {@code null} ou vide = inchange (pour l'effacer : {@link #effacerMotDePasse}).
     */
    record ReglagesModifies(String url, String utilisateur, String nouveauMotDePasse) {

        @Override
        public String toString() {
            return "ReglagesModifies[motDePasse="
                    + (nouveauMotDePasse == null || nouveauMotDePasse.isBlank() ? "non fourni" : "fourni") + "]";
        }
    }

    private record Instantane(long version, String url, String utilisateur, String motDePasse) {

        @Override
        public String toString() {
            return "Instantane[version=" + version + "]";
        }
    }

    private final ReglagesLldapRepository repository;
    private final Environment env;
    private final ChiffrementSecrets chiffreur;
    private final AtomicLong generation = new AtomicLong();
    private volatile Instantane cache;

    ConfigurationLldap(ReglagesLldapRepository repository, Environment env, ChiffrementSecrets chiffreur) {
        this.repository = repository;
        this.env = env;
        this.chiffreur = chiffreur;
    }

    // --- Lecture ---

    /** Valeurs resolues ; present seulement si l'adresse, l'identifiant et le mot de passe sont tous renseignes. */
    Optional<Effectif> effectif() {
        Instantane i = instantane();
        if (i.url().isEmpty() || i.utilisateur().isEmpty() || i.motDePasse().isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new Effectif(i.url(), i.utilisateur(), i.motDePasse()));
    }

    long version() {
        return instantane().version();
    }

    /** Oublie l'instantane (relu a la prochaine lecture) et empeche de publier toute lecture deja en cours. */
    synchronized void invalider() {
        generation.incrementAndGet();
        cache = null;
    }

    @Override
    public String toString() {
        return "ConfigurationLldap";
    }

    private Instantane instantane() {
        Instantane c = cache;
        if (c == null) {
            long g = generation.get();
            c = construire();
            synchronized (this) {
                if (generation.get() == g) {
                    cache = c;
                }
            }
        }
        return c;
    }

    private Instantane construire() {
        ReglagesLldap r = repository.findById(ReglagesLldap.ID_UNIQUE).orElse(null);
        String url = choisir(r == null ? null : r.getUrl(), P_URL);
        String utilisateur = choisir(r == null ? null : r.getServiceUser(), P_UTILISATEUR);
        String motDePasse;
        if (r != null && notBlank(r.getServicePassword())) {
            try {
                motDePasse = chiffreur.dechiffrer(r.getServicePassword());
            } catch (RuntimeException e) {
                LOG.warn("lldap : le mot de passe enregistre est illisible (cle changee ou donnee alteree) ; "
                        + "il est ignore et l'annuaire est considere comme non configure.");
                motDePasse = "";
            }
        } else {
            motDePasse = propriete(P_MOT_DE_PASSE);
            // Jamais le mot de passe de l'environnement avec une adresse en base d'une autre origine.
            if (!motDePasse.isEmpty() && r != null && notBlank(r.getUrl())
                    && !memeOrigine(origine(url), origine(propriete(P_URL)))) {
                motDePasse = "";
            }
        }
        return new Instantane(r == null ? 0L : r.getVersion(), url, utilisateur, motDePasse);
    }

    private String choisir(String enBase, String cleEnvironnement) {
        return notBlank(enBase) ? enBase.trim() : propriete(cleEnvironnement);
    }

    private String propriete(String cle) {
        String v = env.getProperty(cle);
        return v == null ? "" : v.trim();
    }

    // --- Lecture brute (ecran d'administration) ---

    @Transactional(readOnly = true)
    ReglagesEnBase lireReglagesEnBase() {
        ReglagesLldap r = repository.findById(ReglagesLldap.ID_UNIQUE).orElse(null);
        if (r == null) {
            return new ReglagesEnBase("", "", false, 0L, "", null);
        }
        return new ReglagesEnBase(nn(r.getUrl()), nn(r.getServiceUser()), notBlank(r.getServicePassword()),
                r.getVersion(), nn(r.getModifiePar()), r.getModifieA());
    }

    /**
     * Etat EFFECTIF pour l'ecran, avec la provenance de chaque valeur (base ou environnement). Aucun mot de passe : un
     * simple booleen. L'adresse et l'identifiant ne sont pas des secrets.
     */
    record EtatEffectif(boolean configure, String url, boolean urlDeEnvironnement, String utilisateur,
            boolean utilisateurDeEnvironnement, boolean motDePasseDefini, boolean motDePasseDeEnvironnement, boolean motDePasseIllisible) {
    }

    EtatEffectif etatEffectif() {
        Instantane i = instantane();
        ReglagesEnBase b = lireReglagesEnBase();
        boolean motDePasse = !i.motDePasse().isEmpty();
        boolean urlDeEnvironnement = b.url().isBlank() && !i.url().isEmpty();
        // Une adresse d'environnement portant identifiants, fragment ou requete n'est jamais affichee.
        String url = urlDeEnvironnement && !affichable(i.url()) ? "" : i.url();
        return new EtatEffectif(effectif().isPresent(), url, urlDeEnvironnement,
                i.utilisateur(), b.utilisateur().isBlank() && !i.utilisateur().isEmpty(), motDePasse,
                motDePasse && !b.motDePasseDefini(), b.motDePasseDefini() && !motDePasse);
    }

    private static boolean affichable(String adresse) {
        try {
            URI u = new URI(adresse);
            return u.getRawUserInfo() == null && u.getRawFragment() == null && u.getRawQuery() == null;
        } catch (URISyntaxException e) {
            return false;
        }
    }

    private static String nn(String v) {
        return v == null ? "" : v;
    }

    // --- Ecriture ---

    /**
     * Valide, ecrit sous verrou et incremente la version. Une valeur invalide leve une
     * {@link IllegalArgumentException} au message fixe (jamais la valeur) AVANT toute ecriture.
     */
    @Transactional
    void enregistrer(ReglagesModifies m, String auteur) {
        if (m == null) {
            throw new IllegalArgumentException("Reglages absents.");
        }
        // La ligne unique doit exister AVANT le verrou : sinon deux premieres ecritures simultanees ne se serialisent pas.
        repository.creerSiAbsente();
        ReglagesLldap existante = repository.verrouiller().orElse(null);
        String url = fusion(m.url(), existante == null ? null : existante.getUrl());
        String utilisateur = fusion(m.utilisateur(), existante == null ? null : existante.getServiceUser());
        String motDePasse = m.nouveauMotDePasse() == null || m.nouveauMotDePasse().isBlank() ? null
                : m.nouveauMotDePasse();

        longueur(url, MAX_ADRESSE, "L'adresse de l'annuaire est trop longue.");
        longueur(utilisateur, MAX_IDENTIFIANT, "L'identifiant de service est trop long.");
        longueur(motDePasse, MAX_MOT_DE_PASSE, "Le mot de passe de service est trop long.");
        if (url != null) {
            LldapClient.validerUrl(url);
            refuserIdentifiantsEtSuite(url);
        }

        if (url == null && motDePasse == null && existante != null && notBlank(existante.getUrl())
                && notBlank(existante.getServicePassword())) {
            // Adresse effacee : on retombe sur celle de l'environnement ; le mot de passe en base ne doit pas
            // la suivre si elle est d'une autre origine que celle qu'on efface.
            String env = propriete(P_URL);
            if (!env.isEmpty() && !memeOrigine(origine(env), origine(existante.getUrl()))) {
                throw new IllegalArgumentException(
                        "Changer l'adresse de l'annuaire demande de saisir de nouveau le mot de passe.");
            }
        }
        if (url != null && motDePasse == null) {
            String ancienne = existante != null && notBlank(existante.getUrl()) ? existante.getUrl().trim()
                    : propriete(P_URL);
            boolean motDePasseExistant = existante != null && notBlank(existante.getServicePassword())
                    || !propriete(P_MOT_DE_PASSE).isEmpty();
            if (motDePasseExistant && !memeOrigine(origine(url), origine(ancienne))) {
                throw new IllegalArgumentException(
                        "Changer l'adresse de l'annuaire demande de saisir de nouveau le mot de passe.");
            }
        }

        final String fUrl = url;
        final String fUtilisateur = utilisateur;
        final String chiffre = motDePasse == null ? null : chiffreur.chiffrer(motDePasse);
        modifier(r -> {
            r.setUrl(fUrl);
            r.setServiceUser(fUtilisateur);
            if (chiffre != null) {
                r.setServicePassword(chiffre);
            }
        }, auteur);
    }

    /** Efface SEULEMENT le mot de passe enregistre. */
    @Transactional
    boolean effacerMotDePasse(String auteur) {
        modifier(r -> r.setServicePassword(null), auteur);
        String urlEnBase = repository.verrouiller().map(ReglagesLldap::getUrl).orElse(null);
        // Le mot de passe de l'environnement reprend-il la main ? Seulement avec une adresse de meme origine.
        String env = propriete(P_URL);
        return !propriete(P_MOT_DE_PASSE).isEmpty()
                && (!notBlank(urlEnBase) || memeOrigine(origine(urlEnBase), origine(env)));
    }

    private void modifier(Consumer<ReglagesLldap> changement, String auteur) {
        repository.creerSiAbsente();
        ReglagesLldap r = repository.verrouiller()
                .orElseThrow(() -> new IllegalStateException("Reglages lldap introuvables."));
        changement.accept(r);
        r.setVersion(r.getVersion() + 1);
        r.setModifiePar(auteur == null || auteur.length() <= MAX_IDENTIFIANT ? auteur
                : auteur.substring(0, MAX_IDENTIFIANT));
        r.setModifieA(Instant.now());
        repository.save(r);
        invalidationApresCommit();
    }

    private void invalidationApresCommit() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    invalider();
                }
            });
        } else {
            invalider();
        }
    }

    /** null = inchange (valeur actuelle), vide = efface, sinon la nouvelle valeur. */
    private static String fusion(String saisi, String actuel) {
        String v = saisi == null ? actuel : saisi;
        return v == null || v.isBlank() ? null : v.trim();
    }

    private static boolean notBlank(String v) {
        return v != null && !v.isBlank();
    }

    private static void longueur(String v, int max, String message) {
        if (v != null && v.length() > max) {
            throw new IllegalArgumentException(message);
        }
    }

    /** Origine (schema, hote en minuscules, port avec valeur par defaut) ; null si l'adresse est vide ou illisible. */
    private static String origine(String adresse) {
        if (!notBlank(adresse)) {
            return null;
        }
        try {
            URI u = new URI(adresse.trim());
            if (u.getScheme() == null || u.getHost() == null) {
                return null;
            }
            String schema = u.getScheme().toLowerCase(java.util.Locale.ROOT);
            int port = u.getPort() >= 0 ? u.getPort() : "https".equals(schema) ? 443 : 80;
            return schema + "://" + u.getHost().toLowerCase(java.util.Locale.ROOT) + ":" + port;
        } catch (URISyntaxException e) {
            return null;
        }
    }

    private static boolean memeOrigine(String a, String b) {
        return a != null && a.equals(b);
    }

    /** Refuse identifiants integres, fragment et requete (messages fixes, sans la valeur). */
    private static void refuserIdentifiantsEtSuite(String url) {
        try {
            URI u = new URI(url);
            if (u.getRawUserInfo() != null || u.getRawFragment() != null || u.getRawQuery() != null) {
                throw new IllegalArgumentException(
                        "L'adresse de l'annuaire ne doit contenir ni identifiants, ni fragment, ni requete.");
            }
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("L'adresse de l'annuaire est invalide.");
        }
    }
}
