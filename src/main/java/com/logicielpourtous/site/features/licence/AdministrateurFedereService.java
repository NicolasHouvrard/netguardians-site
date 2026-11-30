package com.logicielpourtous.site.features.licence;

import java.util.Locale;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Tient la liste des e-mails administrateurs federes d'un compte de licence : normalisation (trim +
 * minuscules), validation, plafond par compte, doublons ignores, retrait limite au compte vise.
 * Le journal ne porte que l'auteur, l'e-mail et l'action.
 */
@Service
public class AdministrateurFedereService {

    static final int MAX_PAR_COMPTE = 200;
    static final int LONGUEUR_MAX_EMAIL = 254;
    private static final Pattern FORME_EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+$");

    private static final Logger log = LoggerFactory.getLogger(AdministrateurFedereService.class);

    private final AdministrateurFedereRepository repository;

    public AdministrateurFedereService(AdministrateurFedereRepository repository) {
        this.repository = repository;
    }

    /**
     * @throws IllegalArgumentException e-mail vide, trop long ou de forme invalide, ou liste deja
     *     pleine ; un doublon (meme e-mail, casse comprise) n'est PAS une erreur et ne cree rien.
     */
    @Transactional
    public void ajouter(Long compteId, String emailBrut, String auteur) {
        String email = emailBrut == null ? "" : emailBrut.strip().toLowerCase(Locale.ROOT);
        if (email.isEmpty() || email.length() > LONGUEUR_MAX_EMAIL || !FORME_EMAIL.matcher(email).matches()) {
            throw new IllegalArgumentException("Adresse e-mail invalide.");
        }
        if (repository.existsByCompteIdAndEmail(compteId, email)) {
            return;
        }
        if (repository.countByCompteLicenceId(compteId) >= MAX_PAR_COMPTE) {
            throw new IllegalArgumentException(
                    "La liste est limitée à " + MAX_PAR_COMPTE + " administrateurs fédérés par compte.");
        }
        AdministrateurFedere ligne = new AdministrateurFedere();
        ligne.setCompteLicenceId(compteId);
        ligne.setEmail(email);
        ligne.setAjoutePar(auteur);
        repository.save(ligne);
        log.info("Administrateur fédéré : auteur={} email={} action=ajout compte={}", auteur, email, compteId);
    }

    /** @throws IllegalArgumentException si la ligne n'existe pas OU n'appartient pas a ce compte (rien n'est supprime). */
    @Transactional
    public void retirer(Long compteId, Long adminId, String auteur) {
        AdministrateurFedere ligne = repository.findById(adminId)
                .filter(a -> compteId.equals(a.getCompteLicenceId()))
                .orElseThrow(() -> new IllegalArgumentException("Administrateur fédéré introuvable pour ce compte."));
        repository.delete(ligne);
        log.info("Administrateur fédéré : auteur={} email={} action=retrait compte={}", auteur, ligne.getEmail(), compteId);
    }
}
