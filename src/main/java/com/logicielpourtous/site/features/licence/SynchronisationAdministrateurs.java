package com.logicielpourtous.site.features.licence;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import com.logicielpourtous.site.features.commun.ComptesAdministrateurs;
import com.logicielpourtous.site.features.commun.ComptesAdministrateurs.StatutCompte;

/**
 * Cote serveur enrole : applique la liste des administrateurs federes lue sur le Maitre ({@link
 * LicenceClient#lireAdministrateurs()}) aux comptes locaux, via le contrat {@link ComptesAdministrateurs}.
 * <ul>
 *   <li>e-mail sans compte : compte administrateur cree sans mot de passe utilisable, note « compte cree » ;</li>
 *   <li>compte actif sans role administrateur, e-mail verifie : role ajoute, note « role ajoute » (son mot de passe
 *       local est alors rendu inutilisable par le contrat) ; e-mail non verifie : jamais promu (journalise) ;</li>
 *   <li>compte inactif sans role administrateur : jamais reactive (journalise et ignore) ;</li>
 *   <li>compte deja administrateur : rien n'est change ni note ;</li>
 *   <li>e-mail note localement mais absent de la liste : role retire, et compte desactive s'il avait ete cree par
 *       la synchronisation (jamais supprime). Un compte sans ligne locale n'est jamais touche.</li>
 * </ul>
 * Echec ferme : sans liste valide (Maitre injoignable, statut autre que 200, contenu invalide, plus de {@value
 * #MAX_EMAILS} e-mails), rien ne change. Les retraits sont simules avant d'etre appliques : s'ils laissaient le
 * serveur sans aucun administrateur actif, aucun n'est fait (avertissement journalise).
 * <p>
 * Un seul passage a la fois ({@link ReentrantLock}) ; chaque operation sur un compte a sa propre transaction, pour
 * que le verrou ne soit rendu qu'une fois les ecritures validees.
 */
@Service
@ConditionalOnProperty(name = "app.licence.master-url")
public class SynchronisationAdministrateurs {

    static final int MAX_EMAILS = 200;
    static final int LONGUEUR_MAX_EMAIL = 254;
    private static final Pattern FORME_EMAIL = Pattern.compile("^[^@\\s\\p{Cntrl}]+@[^@\\s\\p{Cntrl}]+$");

    private static final Logger log = LoggerFactory.getLogger(SynchronisationAdministrateurs.class);

    private final LicenceClient client;
    private final ComptesAdministrateurs comptes;
    private final AdministrateurFedereLocalRepository locaux;
    private final ReentrantLock verrou = new ReentrantLock();

    public SynchronisationAdministrateurs(LicenceClient client, ComptesAdministrateurs comptes,
                                          AdministrateurFedereLocalRepository locaux) {
        this.client = client;
        this.comptes = comptes;
        this.locaux = locaux;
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
        Map<String, AdministrateurFedereLocal> notes = locaux.findAll().stream()
                .collect(Collectors.toMap(AdministrateurFedereLocal::getEmail, Function.identity(), (a, b) -> a));

        // Plan : ajouts (creation ou promotion) puis retraits, en simulant le nombre d'administrateurs actifs.
        long actifs = comptes.compterAdministrateursActifs();
        List<String> aCreer = new ArrayList<>();
        List<String> aPromouvoir = new ArrayList<>();
        for (String email : voulus) {
            Optional<StatutCompte> statut;
            try {
                statut = comptes.trouver(email);
            } catch (RuntimeException e) {
                log.warn("Administrateur fédéré ignoré (compte ambigu) : {}", email);
                continue;
            }
            if (statut.isEmpty()) {
                aCreer.add(email);
                actifs++;
            } else if (!statut.get().administrateur()) {
                if (statut.get().actif() && !statut.get().emailVerifie()) {
                    log.warn("Administrateur fédéré ignoré (adresse du compte non vérifiée) : {}", email);
                } else if (statut.get().actif()) {
                    aPromouvoir.add(email);
                    actifs++;
                } else {
                    log.warn("Administrateur fédéré ignoré (compte inactif, non réactivé) : {}", email);
                }
            }
        }
        List<AdministrateurFedereLocal> aRetirer = new ArrayList<>();
        for (AdministrateurFedereLocal note : notes.values()) {
            if (voulus.contains(note.getEmail())) {
                continue;
            }
            aRetirer.add(note);
            try {
                Optional<StatutCompte> statut = comptes.trouver(note.getEmail());
                if (statut.isPresent() && statut.get().actif() && statut.get().administrateur()
                        && (note.isRoleAjouteParSynchro() || note.isCompteCreeParSynchro())) {
                    actifs--;
                }
            } catch (RuntimeException e) {
                actifs--; // compte ambigu : compte comme un retrait, par prudence
            }
        }
        if (!aRetirer.isEmpty() && actifs < 1) {
            log.warn("Administrateurs fédérés : les retraits laisseraient ce serveur sans administrateur actif, "
                    + "aucun retrait effectué");
            aRetirer.clear();
        }

        for (String email : aCreer) {
            appliquer(email, () -> {
                comptes.creerAdministrateurSansMotDePasse(email);
                noter(email, notes.get(email), true);
            });
        }
        for (String email : aPromouvoir) {
            appliquer(email, () -> {
                comptes.accorderAdministrateur(email);
                noter(email, notes.get(email), false);
            });
        }
        for (AdministrateurFedereLocal note : aRetirer) {
            appliquer(note.getEmail(), () -> retirer(note));
        }
    }

    private void retirer(AdministrateurFedereLocal note) {
        String email = note.getEmail();
        Optional<StatutCompte> statut = comptes.trouver(email);
        if (statut.isPresent()) {
            if ((note.isRoleAjouteParSynchro() || note.isCompteCreeParSynchro()) && statut.get().administrateur()) {
                comptes.retirerAdministrateur(email);
            }
            if (note.isCompteCreeParSynchro() && statut.get().actif()) {
                comptes.desactiver(email);
            }
        }
        locaux.delete(note);
        log.info("Administrateur fédéré retiré : {}", email);
    }

    private void noter(String email, AdministrateurFedereLocal existante, boolean cree) {
        AdministrateurFedereLocal note = existante != null ? existante : new AdministrateurFedereLocal();
        note.setEmail(email);
        note.setCompteCreeParSynchro(cree || note.isCompteCreeParSynchro());
        note.setRoleAjouteParSynchro(true);
        if (note.getAjouteA() == null) {
            note.setAjouteA(java.time.Instant.now());
        }
        locaux.save(note);
        log.info("Administrateur fédéré ajouté : {}", email);
    }

    private static void appliquer(String email, Runnable operation) {
        try {
            operation.run();
        } catch (RuntimeException e) {
            log.warn("Administrateur fédéré : opération impossible pour {} ({})", email, e.getClass().getSimpleName());
        }
    }

    /**
     * Normalise la liste (espaces retires, minuscules), ecarte les e-mails invalides et fusionne les doublons ; vide
     * (liste rejetee en entier) si elle compte plus de {@value #MAX_EMAILS} entrees.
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
        int ecartes = 0;
        for (String e : brute) {
            String email = e == null ? "" : e.strip().toLowerCase(Locale.ROOT);
            if (email.isEmpty() || email.length() > LONGUEUR_MAX_EMAIL || !FORME_EMAIL.matcher(email).matches()) {
                ecartes++;
            } else {
                emails.add(email);
            }
        }
        if (ecartes > 0) {
            log.warn("Administrateurs fédérés : {} entrée(s) invalide(s) écartée(s)", ecartes);
        }
        return Optional.of(emails);
    }
}
