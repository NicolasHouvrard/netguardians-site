package com.logicielpourtous.site.features.licence;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

import com.logicielpourtous.site.features.commun.AdressesEmail;
import com.logicielpourtous.site.features.commun.ComptesAdministrateurs;
import com.logicielpourtous.site.features.commun.ComptesAdministrateurs.StatutCompte;

/**
 * Cote serveur enrole : applique la liste des administrateurs federes lue sur le Maitre ({@link
 * LicenceClient#lireAdministrateurs()}) aux comptes locaux, via le contrat {@link ComptesAdministrateurs}.
 * <ul>
 *   <li>e-mail sans compte : compte administrateur cree, ouvert seulement par la connexion unique, note « compte
 *       cree » ;</li>
 *   <li>compte actif sans role administrateur, e-mail verifie : role ajoute (le compte devient ouvert seulement par
 *       la connexion unique), note « role ajoute » ; e-mail non verifie ou compte inactif : rien (journalise) ;</li>
 *   <li>compte deja administrateur : rien n'est change ni note ;</li>
 *   <li>ligne locale dont l'adresse n'est plus dans la liste, ou dont le compte porte desormais une autre adresse :
 *       role retire au compte de la ligne (par son identifiant), compte desactive s'il avait ete cree par la
 *       synchronisation (jamais supprime). Un compte sans ligne locale n'est jamais touche ; une ligne dont le compte
 *       est introuvable est conservee (journalise).</li>
 *   <li>compte cree puis desactive par la synchronisation : sa ligne est gardee (« desactive par la synchronisation ») ;
 *       si l'adresse revient dans la liste, ce compte est reactive avec son role. Un compte desactive par quelqu'un
 *       d'autre n'est jamais reactive.</li>
 * </ul>
 * Ordre : les ajouts d'abord, puis le nombre d'administrateurs actifs est relu en base et les retraits sont simules
 * contre ce nombre : s'ils laissaient le serveur sans aucun administrateur actif, aucun n'est fait. Un ajout en echec
 * ne compte donc jamais.
 * <p>
 * Echec ferme : sans liste valide (Maitre injoignable, statut autre que 200, contenu invalide, une seule entree
 * invalide, plus de {@value #MAX_EMAILS} entrees), rien ne change.
 * <p>
 * Chaque operation sur un compte et l'ecriture de sa ligne locale forment une seule transaction. Un seul passage a la
 * fois ({@link ReentrantLock}), rendu apres la validation de chaque transaction.
 */
@Service
@ConditionalOnProperty(name = "app.licence.master-url")
public class SynchronisationAdministrateurs {

    static final int MAX_EMAILS = 200;

    private static final Logger log = LoggerFactory.getLogger(SynchronisationAdministrateurs.class);

    private final LicenceClient client;
    private final ComptesAdministrateurs comptes;
    private final AdministrateurFedereLocalRepository locaux;
    private final TransactionOperations transactions;
    private final ReentrantLock verrou = new ReentrantLock();

    public SynchronisationAdministrateurs(LicenceClient client, ComptesAdministrateurs comptes,
                                          AdministrateurFedereLocalRepository locaux, TransactionOperations transactions) {
        this.client = client;
        this.comptes = comptes;
        this.locaux = locaux;
        this.transactions = transactions;
    }

    /** Un passage complet ; aucune exception n'en sort. */
    public void synchroniser() {
        verrou.lock();
        try {
            passage();
        } catch (RuntimeException e) {
            log.warn("Administrateurs fédérés : passage interrompu ({})", e.getClass().getSimpleName());
        } finally {
            verrou.unlock();
        }
    }

    private void passage() {
        Optional<LicenceClient.AdministrateursLus> lus = client.lireAdministrateurs();
        if (lus.isEmpty()) {
            log.warn("Administrateurs fédérés : liste du Maître indisponible, aucun changement");
            return;
        }
        Optional<Set<String>> liste = valider(lus.get().administrateurs());
        if (liste.isEmpty()) {
            return;
        }
        Set<String> voulus = liste.get();
        ajouter(voulus, notesParEmail());
        retirer(voulus, notesParEmail());
    }

    private Map<String, AdministrateurFedereLocal> notesParEmail() {
        return locaux.findAll().stream()
                .collect(Collectors.toMap(AdministrateurFedereLocal::getEmail, Function.identity(), (a, b) -> a));
    }

    /** Creations et promotions, chacune avec sa ligne locale dans la meme transaction. */
    private void ajouter(Set<String> voulus, Map<String, AdministrateurFedereLocal> notes) {
        for (String email : voulus) {
            AdministrateurFedereLocal note = notes.get(email);
            if (note != null && note.isDesactiveParSynchro()) {
                if (reactiverSiPossible(email, note)) {
                    continue;
                }
                // Compte introuvable, renomme ou reactive par quelqu'un d'autre : la ligne ne dit plus rien de lui,
                // l'adresse suit le chemin ordinaire (la ligne est reecrite par noter()).
            } else if (note != null && detachee(note)) {
                // Le compte de la ligne porte une autre adresse : il est d'abord retire (phase suivante).
                log.warn("Administrateur fédéré : ajout reporté, ligne locale à retirer d'abord : {}", email);
                continue;
            }
            Optional<StatutCompte> statut;
            try {
                statut = comptes.trouver(email);
            } catch (RuntimeException e) {
                log.warn("Administrateur fédéré ignoré (compte ambigu) : {}", email);
                continue;
            }
            if (statut.isEmpty()) {
                appliquer(email, () -> noter(email, comptes.creerAdministrateurSansMotDePasse(email), note, true));
            } else if (!statut.get().administrateur()) {
                if (!statut.get().actif()) {
                    log.warn("Administrateur fédéré ignoré (compte inactif, non réactivé) : {}", email);
                } else if (!statut.get().emailVerifie()) {
                    log.warn("Administrateur fédéré ignoré (adresse du compte non vérifiée) : {}", email);
                } else {
                    appliquer(email, () -> noter(email, comptes.accorderAdministrateur(email), note, false));
                }
            }
        }
    }

    /**
     * Ligne d'un compte cree puis desactive par la synchronisation, adresse revenue dans la liste : le compte est
     * reactive s'il porte toujours cette adresse et est toujours inactif. Vrai si l'adresse est traitee (reactivee, ou
     * tentative journalisee) ; faux si la ligne ne correspond plus au compte (chemin ordinaire).
     */
    private boolean reactiverSiPossible(String email, AdministrateurFedereLocal note) {
        Optional<StatutCompte> compte = compteDe(note);
        if (compte.isEmpty() || !email.equalsIgnoreCase(compte.get().email()) || compte.get().actif()) {
            return false;
        }
        Long userId = compte.get().userId();
        appliquer(email, () -> {
            comptes.reactiverAdministrateur(userId);
            note.setDesactiveParSynchro(false);
            note.setRoleAjouteParSynchro(true);
            note.setAjouteA(Instant.now());
            locaux.save(note);
            log.info("Administrateur fédéré réactivé : {}", email);
        });
        return true;
    }

    /** Vrai si le compte de la ligne existe mais porte desormais une autre adresse que celle de la ligne. */
    private boolean detachee(AdministrateurFedereLocal note) {
        return compteDe(note).map(s -> !note.getEmail().equalsIgnoreCase(s.email())).orElse(false);
    }

    private Optional<StatutCompte> compteDe(AdministrateurFedereLocal note) {
        return note.getUserId() == null ? Optional.empty() : comptes.trouverParId(note.getUserId());
    }

    /** Retraits simules contre le nombre reel d'administrateurs actifs (relu apres les ajouts), puis appliques. */
    private void retirer(Set<String> voulus, Map<String, AdministrateurFedereLocal> notes) {
        long actifs = comptes.compterAdministrateursActifs();
        Map<AdministrateurFedereLocal, StatutCompte> aRetirer = new java.util.LinkedHashMap<>();
        for (AdministrateurFedereLocal note : notes.values()) {
            if (note.isDesactiveParSynchro()) {
                // Deja retire et desactive par un passage precedent : rien a refaire, rien a compter.
                continue;
            }
            Optional<StatutCompte> compte = compteDe(note);
            if (compte.isEmpty()) {
                log.warn("Administrateur fédéré : compte introuvable, ligne locale conservée : {}", note.getEmail());
                continue;
            }
            StatutCompte s = compte.get();
            boolean toujoursVoulu = voulus.contains(note.getEmail()) && note.getEmail().equalsIgnoreCase(s.email());
            if (toujoursVoulu) {
                continue;
            }
            aRetirer.put(note, s);
            if (s.actif() && s.administrateur() && (note.isRoleAjouteParSynchro() || note.isCompteCreeParSynchro())) {
                actifs--;
            }
        }
        if (aRetirer.isEmpty()) {
            return;
        }
        if (actifs < 1) {
            log.warn("Administrateurs fédérés : les retraits laisseraient ce serveur sans administrateur actif, "
                    + "aucun retrait effectué");
            return;
        }
        aRetirer.forEach((note, s) -> appliquer(note.getEmail(), () -> retirer(note, s)));
    }

    private void retirer(AdministrateurFedereLocal note, StatutCompte s) {
        if ((note.isRoleAjouteParSynchro() || note.isCompteCreeParSynchro()) && s.administrateur()) {
            comptes.retirerAdministrateur(s.userId());
        }
        if (note.isCompteCreeParSynchro() && s.actif()) {
            comptes.desactiver(s.userId());
            // Ligne gardee : le compte sera reactive si l'adresse revient dans la liste.
            note.setDesactiveParSynchro(true);
            locaux.save(note);
        } else {
            locaux.delete(note);
        }
        log.info("Administrateur fédéré retiré : {}", note.getEmail());
    }

    private void noter(String email, long userId, AdministrateurFedereLocal existante, boolean cree) {
        AdministrateurFedereLocal note = existante != null ? existante : new AdministrateurFedereLocal();
        note.setEmail(email);
        note.setUserId(userId);
        // Jamais remis a faux : un compte cree par la synchronisation le reste s'il est re-promu.
        boolean dejaCree = existante != null && existante.isCompteCreeParSynchro()
                && Long.valueOf(userId).equals(existante.getUserId());
        note.setCompteCreeParSynchro(cree || dejaCree);
        note.setRoleAjouteParSynchro(true);
        note.setDesactiveParSynchro(false);
        note.setAjouteA(Instant.now());
        locaux.save(note);
        log.info("Administrateur fédéré ajouté : {}", email);
    }

    /** Une operation et sa ligne locale dans une seule transaction ; un echec annule les deux et est journalise. */
    private void appliquer(String email, Runnable operation) {
        try {
            transactions.executeWithoutResult(etat -> operation.run());
        } catch (RuntimeException e) {
            log.warn("Administrateur fédéré : opération impossible pour {} ({})", email, e.getClass().getSimpleName());
        }
    }

    /**
     * Normalise la liste (espaces de bord retires, minuscules) et fusionne les doublons. Vide (liste rejetee en
     * entier, rien ne change) si une seule entree est invalide ou si elle compte plus de {@value #MAX_EMAILS} entrees.
     */
    static Optional<Set<String>> valider(List<String> brute) {
        if (brute == null) {
            return Optional.empty();
        }
        if (brute.size() > MAX_EMAILS) {
            log.warn("Administrateurs fédérés : liste rejetée ({} entrées, au plus {}), aucun changement",
                    brute.size(), MAX_EMAILS);
            return Optional.empty();
        }
        Set<String> emails = new LinkedHashSet<>();
        for (String e : brute) {
            Optional<String> email = AdressesEmail.normaliser(e);
            if (email.isEmpty()) {
                log.warn("Administrateurs fédérés : liste rejetée (entrée invalide), aucun changement");
                return Optional.empty();
            }
            emails.add(email.get());
        }
        return Optional.of(emails);
    }
}
