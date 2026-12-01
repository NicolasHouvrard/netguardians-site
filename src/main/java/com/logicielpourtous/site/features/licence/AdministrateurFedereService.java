package com.logicielpourtous.site.features.licence;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.commun.AdressesEmail;

/**
 * Tient la liste des e-mails administrateurs federes d'un compte de licence : normalisation (trim +
 * minuscules), validation, plafond par compte, doublons ignores, retrait limite au compte vise.
 * Le journal ne porte que l'auteur, l'e-mail et l'action.
 */
@Service
public class AdministrateurFedereService {

    static final int MAX_PAR_COMPTE = 200;

    private static final Logger log = LoggerFactory.getLogger(AdministrateurFedereService.class);

    private final AdministrateurFedereRepository repository;
    private final LicenceServeurRepository licenceServeurRepository;

    public AdministrateurFedereService(AdministrateurFedereRepository repository,
                                       LicenceServeurRepository licenceServeurRepository) {
        this.repository = repository;
        this.licenceServeurRepository = licenceServeurRepository;
    }

    /**
     * @throws IllegalArgumentException e-mail vide, trop long ou de forme invalide, ou liste deja
     *     pleine ; un doublon (meme e-mail, casse comprise) n'est PAS une erreur et ne cree rien.
     */
    @Transactional
    public void ajouter(Long compteId, String emailBrut, String auteur) {
        // Meme normalisation et validation que les serveurs enroles : une adresse saisie ici n'y est jamais rejetee.
        String email = AdressesEmail.normaliser(emailBrut)
                .orElseThrow(() -> new IllegalArgumentException("Adresse e-mail invalide."));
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
        ligne.getServeurIds().clear();
        repository.delete(ligne);
        log.info("Administrateur fédéré : auteur={} email={} action=retrait compte={}", auteur, ligne.getEmail(), compteId);
    }

    /**
     * Fixe la portee d'un administrateur : ensemble vide = tous les serveurs du compte, sinon seulement ceux listes.
     *
     * Si l'ensemble couvre tous les serveurs non revoques du compte, il est stocke vide (= tous).
     *
     * @throws IllegalArgumentException administrateur introuvable pour ce compte, ou serveur n'appartenant pas
     *     a ce compte (rien n'est modifie)
     */
    @Transactional
    public void definirPortee(Long compteId, Long adminId, Set<Long> serveurIds, String auteur) {
        AdministrateurFedere ligne = repository.findById(adminId)
                .filter(a -> compteId.equals(a.getCompteLicenceId()))
                .orElseThrow(() -> new IllegalArgumentException("Administrateur fédéré introuvable pour ce compte."));
        Set<Long> demandes = serveurIds == null ? Set.of() : new HashSet<>(serveurIds);
        Set<Long> duCompte = new HashSet<>();
        List<LicenceServeur> serveurs = licenceServeurRepository.findByCompteId(compteId);
        serveurs.forEach(s -> duCompte.add(s.getId()));
        if (!duCompte.containsAll(demandes)) {
            throw new IllegalArgumentException("Un des serveurs choisis n'appartient pas à ce compte.");
        }
        // Normalisation : couvrir tous les serveurs non revoques = "tous", pour qu'un serveur enrole plus tard
        // ne soit pas exclu sans raison visible.
        Set<Long> actifs = new HashSet<>();
        serveurs.stream().filter(s -> s.getStatut() != LicenceServeur.LicenceServeurStatut.REVOQUE)
                .forEach(s -> actifs.add(s.getId()));
        if (!actifs.isEmpty() && demandes.containsAll(actifs)) {
            demandes = Set.of();
        }
        ligne.getServeurIds().clear();
        ligne.getServeurIds().addAll(demandes);
        repository.save(ligne);
        log.info("Administrateur fédéré : auteur={} email={} action=portee compte={} serveurs={}", auteur,
                ligne.getEmail(), compteId, demandes.isEmpty() ? "tous" : demandes);
    }
}
