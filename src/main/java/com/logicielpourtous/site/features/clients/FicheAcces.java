package com.logicielpourtous.site.features.clients;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.identite.SocieteIdentite;
import com.logicielpourtous.site.features.identite.SocieteIdentiteRepository;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante;

/**
 * Regle d'appartenance des fiches clients ({@code customers}) : un seul point d'entree, a appeler par tous les
 * ecrans et contrats qui lisent ou modifient une fiche. L'identite vient de {@link IdentiteContrat#courante()}, jamais
 * de la requete.
 *
 * <p>Une fiche est accessible a la societe active S si : l'utilisateur a un role d'acces aux ecrans de gestion
 * ({@code ADMIN} ou {@code USER}) ; la fiche est portee par exactement une ligne du registre, dont la societe a la
 * capacite CLIENT et pour partenaire referent S ; S a la capacite PARTENAIRE. L'{@code ADMIN} du partenaire principal voit en plus les
 * fiches sans ligne de registre. Echec ferme : meme refus, meme message, pour une fiche inconnue ou d'un autre
 * partenaire.</p>
 */
@Service
public class FicheAcces {

    static final String FICHE_TYPE = "customers";
    private static final String ROLE_ADMIN = "ROLE_ADMIN";
    private static final String ROLE_USER = "ROLE_USER";

    private final IdentiteContrat identite;
    private final SocieteIdentiteRepository registre;
    private final LienClientRepository liens;
    private final CapaciteSocieteRepository capacites;
    private final PartenaireReferentService referent;

    public FicheAcces(IdentiteContrat identite, SocieteIdentiteRepository registre, LienClientRepository liens,
            CapaciteSocieteRepository capacites,
            PartenaireReferentService referent) {
        this.identite = identite;
        this.registre = registre;
        this.liens = liens;
        this.capacites = capacites;
        this.referent = referent;
    }

    public void exigerLecture(Long customerId) {
        if (!peutLire(customerId)) {
            throw new AccesRefuseException();
        }
    }

    /** Aujourd'hui, modifier suit la meme regle que lire (les droits fins viendront avec ADMIN/MANAGER). */
    public void exigerModification(Long customerId) {
        if (!peutLire(customerId)) {
            throw new AccesRefuseException();
        }
    }

    /**
     * Refus (meme exception que les autres) si l'identite est indisponible (hors requete, societe a choisir).
     */
    @Transactional(readOnly = true)
    public boolean peutLire(Long customerId) {
        IdentiteCourante moi = identiteOuRefus();
        if (customerId == null || !roleAutorise(moi)) {
            return false;
        }
        List<SocieteIdentite> lignes = registre.findByFicheTypeAndFicheId(FICHE_TYPE, customerId);
        if (lignes.isEmpty()) {
            return sansProprietaireVisible(moi, customerId);
        }
        if (lignes.size() != 1) {
            return false;
        }
        Long clientId = lignes.get(0).getId();
        Optional<LienClient> lien = liens.findByClientSocieteId(clientId);
        if (lien.isEmpty()) {
            // Ligne de registre sans lien : fiche sans proprietaire, visible de l'ADMIN du partenaire principal seul.
            return sansProprietaireVisible(moi, customerId);
        }
        if (estAdmin(moi) && perimetreSupplementaire(moi).contains(clientId)) {
            return true;
        }
        Long societeId = moi.societeId();
        return societeId != null && societeId.equals(lien.get().getPartenaireSocieteId())
                && capacites.existsBySocieteIdAndCapacite(societeId, TypeCapacite.PARTENAIRE)
                && capacites.existsBySocieteIdAndCapacite(clientId, TypeCapacite.CLIENT);
    }

    /** Identifiants {@code customers} visibles de l'identite courante. */
    @Transactional(readOnly = true)
    public List<Long> fichesVisibles() {
        IdentiteCourante moi = identiteOuRefus();
        if (!roleAutorise(moi)) {
            return List.of();
        }
        List<Long> visibles = new ArrayList<>();
        Long societeId = moi.societeId();
        if (societeId != null && capacites.existsBySocieteIdAndCapacite(societeId, TypeCapacite.PARTENAIRE)) {
            visibles.addAll(registre.fichesDuPartenaire(societeId));
        }
        if (estAdmin(moi)) {
            Set<Long> supplementaires = perimetreSupplementaire(moi);
            if (!supplementaires.isEmpty()) {
                visibles.addAll(registre.fichesUniquesDesSocietes(supplementaires));
            }
        }
        if (estAdminPrincipal(moi)) {
            visibles.addAll(registre.fichesSansProprietaire());
        }
        return visibles.stream().distinct().toList();
    }

    public boolean estAdmin() {
        return estAdmin(identiteOuRefus());
    }

    /**
     * Role ADMIN du partenaire principal du serveur : societe active nulle (appartenance historique) ou societe
     * par defaut ({@code app.clients.partenaire-defaut-societe-id}). Reglage absent ou invalide : seul le cas
     * societe nulle. Les fiches sans proprietaire ne sont accessibles qu'a lui.
     */
    public boolean estAdminPrincipal() {
        return estAdminPrincipal(identiteOuRefus());
    }

    private boolean estAdminPrincipal(IdentiteCourante moi) {
        if (!estAdmin(moi)) {
            return false;
        }
        Long societeId = moi.societeId();
        if (societeId == null) {
            return true;
        }
        try {
            return societeId.equals(referent.partenaireDefaut());
        }
        catch (PartenaireDefautAbsentException e) {
            return false;
        }
    }

    /** Fiche sans proprietaire : visible de l'ADMIN du partenaire principal seul, si elle existe. */
    private boolean sansProprietaireVisible(IdentiteCourante moi, Long customerId) {
        return estAdminPrincipal(moi) && registre.ficheClientExiste(customerId);
    }

    private IdentiteCourante identiteOuRefus() {
        try {
            return identite.courante();
        }
        catch (IllegalStateException e) {
            throw new AccesRefuseException();
        }
    }

    /**
     * Point d'extension, reserve a l'ADMIN : societes clientes supplementaires visibles (clients des partenaires
     * secondaires). Vide pour l'instant.
     */
    private Set<Long> perimetreSupplementaire(IdentiteCourante moi) {
        return Set.of();
    }

    private static boolean estAdmin(IdentiteCourante moi) {
        return moi.roles().contains(ROLE_ADMIN);
    }

    /** Role d'acces aux ecrans de gestion. La societe active n'est pas exigee ici : voir les cas par methode. */
    private static boolean roleAutorise(IdentiteCourante moi) {
        return moi.roles().contains(ROLE_ADMIN) || moi.roles().contains(ROLE_USER);
    }
}
