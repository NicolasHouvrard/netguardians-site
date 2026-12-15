package com.logicielpourtous.site.features.clients;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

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
 * capacite CLIENT et pour partenaire referent S ; S a la capacite PARTENAIRE. L'{@code ADMIN} voit en plus les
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

    public FicheAcces(IdentiteContrat identite, SocieteIdentiteRepository registre, LienClientRepository liens,
            CapaciteSocieteRepository capacites) {
        this.identite = identite;
        this.registre = registre;
        this.liens = liens;
        this.capacites = capacites;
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

    @Transactional(readOnly = true)
    public boolean peutLire(Long customerId) {
        if (customerId == null) {
            return false;
        }
        IdentiteCourante moi = identite.courante();
        if (!roleAutorise(moi)) {
            return false;
        }
        List<SocieteIdentite> lignes = registre.findByFicheTypeAndFicheId(FICHE_TYPE, customerId);
        if (lignes.isEmpty()) {
            return estAdmin(moi) && registre.ficheClientExiste(customerId);
        }
        if (lignes.size() != 1) {
            return false;
        }
        Long societeId = moi.societeId();
        Long clientId = lignes.get(0).getId();
        if (perimetreSupplementaire(moi).contains(clientId)) {
            return true;
        }
        return capacites.existsBySocieteIdAndCapacite(societeId, TypeCapacite.PARTENAIRE)
                && capacites.existsBySocieteIdAndCapacite(clientId, TypeCapacite.CLIENT)
                && liens.findByClientSocieteId(clientId)
                        .map(l -> societeId.equals(l.getPartenaireSocieteId())).orElse(false);
    }

    /** Identifiants {@code customers} visibles de l'identite courante. */
    @Transactional(readOnly = true)
    public List<Long> fichesVisibles() {
        IdentiteCourante moi = identite.courante();
        if (!roleAutorise(moi)) {
            return List.of();
        }
        List<Long> visibles = new ArrayList<>();
        Long societeId = moi.societeId();
        if (capacites.existsBySocieteIdAndCapacite(societeId, TypeCapacite.PARTENAIRE)) {
            List<Long> clients = liens.findByPartenaireSocieteId(societeId).stream()
                    .map(LienClient::getClientSocieteId)
                    .filter(id -> capacites.existsBySocieteIdAndCapacite(id, TypeCapacite.CLIENT))
                    .collect(Collectors.toCollection(ArrayList::new));
            clients.addAll(perimetreSupplementaire(moi));
            if (!clients.isEmpty()) {
                visibles.addAll(registre.fichesUniquesDesSocietes(clients));
            }
        }
        if (estAdmin(moi)) {
            visibles.addAll(registre.fichesClientsSansLigne());
        }
        return visibles.stream().distinct().toList();
    }

    public boolean estAdmin() {
        return estAdmin(identite.courante());
    }

    /**
     * Point d'extension : societes clientes supplementaires visibles de l'admin (clients des partenaires
     * secondaires). Vide pour l'instant.
     */
    private Set<Long> perimetreSupplementaire(IdentiteCourante moi) {
        return Set.of();
    }

    private static boolean estAdmin(IdentiteCourante moi) {
        return moi.roles().contains(ROLE_ADMIN);
    }

    private static boolean roleAutorise(IdentiteCourante moi) {
        return moi.societeId() != null && (moi.roles().contains(ROLE_ADMIN) || moi.roles().contains(ROLE_USER));
    }
}
