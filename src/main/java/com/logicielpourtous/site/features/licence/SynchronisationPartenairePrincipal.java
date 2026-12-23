package com.logicielpourtous.site.features.licence;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import com.logicielpourtous.site.features.clients.CreationPartenairePrincipalService;
import com.logicielpourtous.site.features.identite.NumerosSociete;

/**
 * Cote serveur enrole : tire le SIREN du partenaire principal designe par le Maitre ({@link
 * LicenceClient#lirePartenairePrincipal()}) et le range dans la ligne unique {@link ReglageServeur} ({@code id} = 1).
 * <ul>
 *   <li>lecture indisponible : rien ne change ;</li>
 *   <li>SIREN recu {@code null} : rien ne change (une valeur deja recue n'est jamais effacee) ;</li>
 *   <li>SIREN recu qui n'a pas 9 chiffres apres normalisation : ignore (avertissement) ;</li>
 *   <li>SIREN different de celui range : ligne mise a jour (ou creee), date de reception renouvelee ;</li>
 *   <li>SIREN, raison sociale et e-mail identiques : rien (une raison sociale ou un e-mail recu {@code null} garde la valeur rangee).</li>
 * </ul>
 * Une fois les trois valeurs connues (recues maintenant ou rangees plus tot), chaque passage demande au service de
 * creation du partenaire principal de creer sa societe si elle n'existe pas encore (premier enrolement ; idempotent).
 * Aucune exception n'en sort. Un seul passage a la fois ({@link ReentrantLock}).
 */
@Service
@ConditionalOnProperty(name = "app.licence.master-url")
public class SynchronisationPartenairePrincipal {

    private static final Logger log = LoggerFactory.getLogger(SynchronisationPartenairePrincipal.class);

    private final LicenceClient client;
    private final ReglageServeurRepository reglages;
    private final CreationPartenairePrincipalService creation;
    private final com.logicielpourtous.site.features.clients.ManagersService managers;
    private final ReentrantLock verrou = new ReentrantLock();

    public SynchronisationPartenairePrincipal(LicenceClient client, ReglageServeurRepository reglages,
            CreationPartenairePrincipalService creation,
            com.logicielpourtous.site.features.clients.ManagersService managers) {
        this.managers = managers;
        this.client = client;
        this.reglages = reglages;
        this.creation = creation;
    }

    /** Un passage complet ; aucune exception n'en sort. */
    public void synchroniser() {
        verrou.lock();
        try {
            try {
                passage();
            } catch (RuntimeException e) {
                log.warn("Partenaire principal : passage interrompu ({})", e.getClass().getSimpleName());
            }
            rattraperLeRole();
        } finally {
            verrou.unlock();
        }
    }

    /**
     * Donne le role dedie du principal a ses gestionnaires si personne ne l'a (principal deja en place, premier
     * gestionnaire parti) ; idempotent, jamais d'exception.
     */
    private void rattraperLeRole() {
        try {
            managers.rattraperRolePrincipal();
        } catch (RuntimeException e) {
            log.warn("Partenaire principal : rattrapage du role dedie en échec ({})", e.getClass().getSimpleName());
        }
    }

    private void passage() {
        Optional<LicenceClient.PartenairePrincipalLu> lu = client.lirePartenairePrincipal();
        if (lu.isEmpty()) {
            log.warn("Partenaire principal : lecture indisponible, aucun changement");
            return;
        }
        String brut = lu.get().siren();
        if (brut == null) {
            return;
        }
        String siren = NumerosSociete.chiffres(brut);
        if (siren == null || !siren.matches("\\d{9}")) {
            log.warn("Partenaire principal : SIREN reçu invalide, ignoré");
            return;
        }
        String raisonSociale = nettoyer(lu.get().raisonSociale(), "raison sociale");
        String email = nettoyer(lu.get().email(), "e-mail");
        ReglageServeur ligne = reglages.findById(ReglageServeur.ID_UNIQUE).orElse(null);
        String ancien = ligne == null ? null : ligne.getPartenairePrincipalSiren();
        // Une valeur recue null n'efface jamais la valeur deja rangee POUR LE MEME SIREN ; pour un autre SIREN, les
        // valeurs rangees appartiennent a une autre designation et ne sont jamais reutilisees.
        boolean memeSiren = ligne != null && siren.equals(ancien);
        String raisonFinale = raisonSociale != null ? raisonSociale
                : (memeSiren ? ligne.getPartenairePrincipalRaisonSociale() : null);
        String emailFinal = email != null ? email : (memeSiren ? ligne.getPartenairePrincipalEmail() : null);
        // Autorisation de creer, rangee avec la ligne (jamais deduite du seul SIREN courant) : vraie au premier enrolement
        // (SIREN range vide), fausse des qu'un SIREN non vide en remplace un autre, conservee sinon jusqu'a ce que la
        // creation aboutisse. Une ligne anterieure a cette regle vaut faux (echec ferme).
        boolean ancienVide = ancien == null || ancien.isBlank();
        boolean autorisee = ancienVide ? true : (memeSiren && ligne.isCreationAutorisee());
        boolean inchange = ligne != null && memeSiren
                && Objects.equals(raisonFinale, ligne.getPartenairePrincipalRaisonSociale())
                && Objects.equals(emailFinal, ligne.getPartenairePrincipalEmail())
                && autorisee == ligne.isCreationAutorisee();
        if (!inchange) {
            if (ligne == null) {
                ligne = new ReglageServeur();
            }
            ligne.setPartenairePrincipalSiren(siren);
            ligne.setPartenairePrincipalRaisonSociale(raisonFinale);
            ligne.setPartenairePrincipalEmail(emailFinal);
            ligne.setCreationAutorisee(autorisee);
            ligne.setRecuA(Instant.now());
            reglages.save(ligne);
            // Ni la raison sociale ni l'e-mail ne sont journalises.
            log.info("Partenaire principal du serveur : ancien={} nouveau={}", ancien, siren);
        }
        // Le SIREN recu est, a ce point, celui qui est range : la creation exige l'autorisation rangee.
        if (autorisee && creerSiPossible(siren, raisonFinale, emailFinal)) {
            ligne.setCreationAutorisee(false);
            reglages.save(ligne);
        }
    }

    /**
     * Premier enrolement : seulement si les trois valeurs sont connues. Une erreur de creation (tout est alors annule)
     * n'empeche pas la ligne rangee d'exister ; le tirage suivant reessaie. Renvoie vrai quand la societe existe
     * desormais avec la capacite PARTENAIRE (creee ou deja presente) : l'autorisation de creer peut alors tomber.
     */
    private boolean creerSiPossible(String siren, String raisonSociale, String email) {
        if (raisonSociale == null || email == null) {
            return false;
        }
        try {
            CreationPartenairePrincipalService.Resultat r = creation.creerSiAbsent(siren, raisonSociale, email);
            switch (r) {
                case CREE -> log.info("Partenaire principal : société créée pour le SIREN {}", siren);
                case SOCIETE_SANS_CAPACITE_PARTENAIRE -> log.warn(
                        "Partenaire principal : une société du SIREN {} existe sans la capacité PARTENAIRE, rien n'est créé", siren);
                case DONNEES_INCOMPLETES, CREATION_REFUSEE -> log.warn("Partenaire principal : création impossible ({})", r);
                case DEJA_PRESENT, SERVEUR_MAITRE -> { }
            }
            return r == CreationPartenairePrincipalService.Resultat.CREE
                    || r == CreationPartenairePrincipalService.Resultat.DEJA_PRESENT;
        } catch (RuntimeException e) {
            log.warn("Partenaire principal : création en échec, tout est annulé ({})", e.getClass().getSimpleName());
            return false;
        }
    }

    /** Valeur texte rognee ; {@code null} si absente, vide ou trop longue pour la colonne (ignoree). */
    private static String nettoyer(String valeur, String nom) {
        if (valeur == null) {
            return null;
        }
        String rogne = valeur.strip();
        if (rogne.isEmpty() || rogne.length() > 255) {
            // La valeur elle-meme n'est jamais journalisee.
            log.warn("Partenaire principal : {} reçu(e) vide ou trop long(ue), ignoré(e)", nom);
            return null;
        }
        return rogne;
    }
}
