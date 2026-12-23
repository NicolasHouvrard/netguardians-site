package com.logicielpourtous.site.features.licence;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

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
 * Aucune exception n'en sort. Un seul passage a la fois ({@link ReentrantLock}).
 */
@Service
@ConditionalOnProperty(name = "app.licence.master-url")
public class SynchronisationPartenairePrincipal {

    private static final Logger log = LoggerFactory.getLogger(SynchronisationPartenairePrincipal.class);

    private final LicenceClient client;
    private final ReglageServeurRepository reglages;
    private final ReentrantLock verrou = new ReentrantLock();

    public SynchronisationPartenairePrincipal(LicenceClient client, ReglageServeurRepository reglages) {
        this.client = client;
        this.reglages = reglages;
    }

    /** Un passage complet ; aucune exception n'en sort. */
    public void synchroniser() {
        verrou.lock();
        try {
            passage();
        } catch (RuntimeException e) {
            log.warn("Partenaire principal : passage interrompu ({})", e.getClass().getSimpleName());
        } finally {
            verrou.unlock();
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
        String raisonSociale = nettoyer(lu.get().raisonSociale());
        String email = nettoyer(lu.get().email());
        ReglageServeur ligne = reglages.findById(ReglageServeur.ID_UNIQUE).orElse(null);
        String ancien = ligne == null ? null : ligne.getPartenairePrincipalSiren();
        // Une valeur recue null n'efface jamais la valeur deja rangee.
        String raisonFinale = raisonSociale != null ? raisonSociale
                : (ligne == null ? null : ligne.getPartenairePrincipalRaisonSociale());
        String emailFinal = email != null ? email : (ligne == null ? null : ligne.getPartenairePrincipalEmail());
        if (ligne != null && siren.equals(ancien)
                && Objects.equals(raisonFinale, ligne.getPartenairePrincipalRaisonSociale())
                && Objects.equals(emailFinal, ligne.getPartenairePrincipalEmail())) {
            return;
        }
        if (ligne == null) {
            ligne = new ReglageServeur();
        }
        ligne.setPartenairePrincipalSiren(siren);
        ligne.setPartenairePrincipalRaisonSociale(raisonFinale);
        ligne.setPartenairePrincipalEmail(emailFinal);
        ligne.setRecuA(Instant.now());
        reglages.save(ligne);
        // Ni la raison sociale ni l'e-mail ne sont journalises.
        log.info("Partenaire principal du serveur : ancien={} nouveau={}", ancien, siren);
    }

    /** Valeur texte rognee ; {@code null} si absente, vide ou trop longue pour la colonne (ignoree). */
    private static String nettoyer(String valeur) {
        if (valeur == null) {
            return null;
        }
        String rogne = valeur.strip();
        return rogne.isEmpty() || rogne.length() > 255 ? null : rogne;
    }
}
