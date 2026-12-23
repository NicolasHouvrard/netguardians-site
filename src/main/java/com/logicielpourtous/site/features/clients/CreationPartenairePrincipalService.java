package com.logicielpourtous.site.features.clients;

import java.util.concurrent.locks.ReentrantLock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.logicielpourtous.site.features.commun.ServerRole;
import com.logicielpourtous.site.features.commun.ServerRoleProperties;
import com.logicielpourtous.site.features.identite.NumerosSociete;
import com.logicielpourtous.site.features.identite.SocieteIdentite;
import com.logicielpourtous.site.features.identite.SocieteIdentiteRepository;
import com.logicielpourtous.site.sdk.GestionPartenairesContrat.CreationPartenaire;
import com.logicielpourtous.site.sdk.GestionPartenairesContrat.ResultatPartenaire;

/**
 * Premier enrôlement d'un serveur : crée la société du partenaire principal désigné par le Maître (société, capacité
 * PARTENAIRE, tenant et schéma, premier manager) à partir du SIREN, de la raison sociale et de l'e-mail reçus.
 *
 * <p>La création elle-même est celle de {@link CreationPartenaireService#creer} : une seule transaction, toute erreur
 * annule tout, schéma compris. Ce service ne fait que trancher les cas où il ne faut RIEN créer :
 * <ul>
 *   <li>société de même SIREN avec la capacité PARTENAIRE : {@link Resultat#DEJA_PRESENT}, rien n'est écrit ;</li>
 *   <li>société de même SIREN sans cette capacité : {@link Resultat#SOCIETE_SANS_CAPACITE_PARTENAIRE}, rien n'est créé
 *       (échec fermé : aucun droit n'est élargi à partir de données reçues) ; l'écran des serveurs affiche alors
 *       l'avertissement « partenaire principal non résolu » ;</li>
 *   <li>valeur absente ou invalide : {@link Resultat#DONNEES_INCOMPLETES} ; serveur Maître : {@link Resultat#SERVEUR_MAITRE}.</li>
 * </ul>
 * Idempotent. Deux appels simultanés dans la même JVM ne créent qu'un partenaire : un verrou local sérialise le
 * contrôle et la création. Entre deux instances, l'index unique du SIREN garantit l'unicité : la seconde création échoue
 * (exception remontée à l'appelant) et est annulée en entier, schéma compris ; le tirage suivant trouve la société. Ni la raison sociale ni l'e-mail ne sont
 * journalisés.
 */
@Service
public final class CreationPartenairePrincipalService {

    /** Issue d'un appel à {@link #creerSiAbsent}. */
    public enum Resultat {
        CREE,
        DEJA_PRESENT,
        SOCIETE_SANS_CAPACITE_PARTENAIRE,
        DONNEES_INCOMPLETES,
        /** Le Maître est la source de la désignation : il ne crée jamais son principal de cette façon. */
        SERVEUR_MAITRE,
        /** La création de partenaire a refusé la demande (compte inutilisable, par exemple) : rien n'est écrit. */
        CREATION_REFUSEE
    }

    private static final Logger log = LoggerFactory.getLogger(CreationPartenairePrincipalService.class);

    private final CreationPartenaireService creation;
    private final SocieteIdentiteRepository registre;
    private final CapaciteSocieteRepository capacites;
    private final ServerRoleProperties role;
    private final ReentrantLock verrou = new ReentrantLock();

    public CreationPartenairePrincipalService(CreationPartenaireService creation, SocieteIdentiteRepository registre,
            CapaciteSocieteRepository capacites, ServerRoleProperties role) {
        this.creation = creation;
        this.registre = registre;
        this.capacites = capacites;
        this.role = role;
    }

    /**
     * Crée le partenaire principal s'il n'existe pas encore. Une erreur en cours de création (exception) annule tout et
     * remonte à l'appelant ; le prochain tirage réessaie.
     */
    public Resultat creerSiAbsent(String siren, String raisonSociale, String email) {
        if (role.getRole() == ServerRole.MASTER) {
            return Resultat.SERVEUR_MAITRE;
        }
        String sirenNormalise = siren == null ? null : NumerosSociete.chiffres(siren);
        String raison = raisonSociale == null ? "" : raisonSociale.strip();
        String adresse = email == null ? "" : email.strip();
        if (sirenNormalise == null || !NumerosSociete.sirenValide(sirenNormalise) || raison.isEmpty() || adresse.isEmpty()) {
            return Resultat.DONNEES_INCOMPLETES;
        }
        int arobase = adresse.indexOf('@');
        if (arobase < 1) {
            return Resultat.DONNEES_INCOMPLETES;
        }
        String nom = adresse.substring(0, arobase);
        verrou.lock();
        try {
            Resultat existant = etatExistant(sirenNormalise);
            if (existant != null) {
                return existant;
            }
            ResultatPartenaire r;
            try {
                r = creation.creer(new CreationPartenaire(sirenNormalise, null, raison, adresse, nom, true));
            }
            catch (IllegalArgumentException e) {
                // Valeur rejetée par la validation de la création, avant toute écriture.
                return Resultat.DONNEES_INCOMPLETES;
            }
            if ("CREE".equals(r.issue())) {
                return Resultat.CREE;
            }
            if ("SIREN_DEJA_CONNU".equals(r.issue())) {
                // SIREN (ou TVA) déjà connu au contrôle préalable de la création : on relit l'état définitif.
                Resultat apres = etatExistant(sirenNormalise);
                return apres != null ? apres : Resultat.CREATION_REFUSEE;
            }
            log.warn("Partenaire principal : création refusée ({})", r.issue());
            return Resultat.CREATION_REFUSEE;
        }
        finally {
            verrou.unlock();
        }
    }

    /** {@code null} si aucune société n'a ce SIREN. */
    private Resultat etatExistant(String siren) {
        return registre.findBySiren(siren)
            .map(SocieteIdentite::getId)
            .map(id -> capacites.existsBySocieteIdAndCapacite(id, TypeCapacite.PARTENAIRE) ? Resultat.DEJA_PRESENT
                    : Resultat.SOCIETE_SANS_CAPACITE_PARTENAIRE)
            .orElse(null);
    }

}
