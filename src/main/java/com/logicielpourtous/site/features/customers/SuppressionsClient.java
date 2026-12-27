package com.logicielpourtous.site.features.customers;

import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Suppressions de contact, de site et de fiche, avec les comptes de connexion qu'elles emportent : une seule
 * transaction, validee apres un {@code flush()}. Si la base refuse la suppression (cle etrangere), les comptes sont
 * conserves. Appeler ce service depuis un autre bean (le proxy transactionnel ne joue pas en auto-appel).
 */
@Service
public class SuppressionsClient {

    private final ComptesDesContacts comptes;
    private final ContactRepository contactRepository;
    private final SiteRepository siteRepository;
    private final CustomerRepository customerRepository;
    private final JdbcTemplate jdbc;

    SuppressionsClient(ComptesDesContacts comptes, ContactRepository contactRepository,
            SiteRepository siteRepository, CustomerRepository customerRepository, JdbcTemplate jdbc) {
        this.comptes = comptes;
        this.contactRepository = contactRepository;
        this.siteRepository = siteRepository;
        this.customerRepository = customerRepository;
        this.jdbc = jdbc;
    }

    /** Faux (rien supprime) si un compte du contact n'est pas gerable. */
    @Transactional
    public boolean supprimerContact(Long contactId, Long customerId, boolean adminRequis) {
        Contact contact = contactRepository.findById(contactId).orElseThrow();
        if (!comptes.supprimerLesComptes(List.of(contact), customerId, adminRequis)) {
            return false;
        }
        contactRepository.delete(contact);
        contactRepository.flush();
        return true;
    }

    /** Faux (rien supprime) si un compte des contacts du site n'est pas gerable. */
    @Transactional
    public boolean supprimerSite(Long siteId, Long customerId, boolean adminRequis) {
        Site site = siteRepository.findById(siteId).orElseThrow();
        if (!comptes.supprimerLesComptes(contactRepository.findBySiteId(siteId), customerId, adminRequis)) {
            return false;
        }
        siteRepository.delete(site);
        siteRepository.flush();
        return true;
    }

    /** Faux (rien supprime) si un compte des contacts de la fiche n'est pas gerable, ou si la fiche est celle d'un partenaire. */
    @Transactional
    public boolean supprimerFiche(Long customerId, boolean adminRequis) {
        if (estFicheDUnPartenaire(customerId)) {
            return false; // garde-fou : la fiche d'un partenaire ne se supprime pas par cet ecran
        }
        if (!comptes.supprimerLesComptes(contactRepository.findByCustomerId(customerId), customerId, adminRequis)) {
            return false;
        }
        customerRepository.deleteById(customerId);
        customerRepository.flush();
        nettoyerLeRegistre(customerId);
        return true;
    }

    private boolean estFicheDUnPartenaire(Long customerId) {
        Integer n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM societes_identites s JOIN societe_capacites k ON k.societe_id = s.id "
                        + "WHERE s.fiche_type = 'customers' AND s.fiche_id = ? AND k.capacite = 'PARTENAIRE'",
                Integer.class, customerId);
        return n == null || n > 0;
    }

    /** Tables dont une ligne peut referencer une societe cliente du registre (hors lien et capacites propres). */
    private static final List<String> REFERENCES_SOCIETE = List.of(
            "SELECT COUNT(*) FROM demandes_changement_partenaire WHERE client_societe_id = ? OR nouveau_partenaire_societe_id = ?",
            // Les droits de depart d'un client (modele_droits_client) ne bloquent pas : ils sont supprimes avec la societe.
            // Un droit pose explicitement hors modele reste une reference bloquante, comme avant.
            "SELECT COUNT(*) FROM plafonds_client WHERE client_societe_id = ? AND droit NOT IN (SELECT droit FROM modele_droits_client)",
            "SELECT COUNT(*) FROM reglages_manager WHERE client_societe_id = ? AND droit NOT IN (SELECT droit FROM modele_droits_client)",
            "SELECT COUNT(*) FROM appartenances WHERE societe_id = ?",
            "SELECT COUNT(*) FROM demandes_societe_connue WHERE societe_identite_id = ?",
            "SELECT COUNT(*) FROM partenaires_etat WHERE societe_id = ?",
            "SELECT COUNT(*) FROM liens_clients WHERE partenaire_societe_id = ?");

    /**
     * Le registre ne doit pas garder de reference vers une fiche disparue. Pour chaque ligne qui la designait : si la
     * societe n'est pas un partenaire et que rien d'autre ne la reference, on la retire avec son lien client et ses
     * capacites ; sinon on garde la societe mais on efface seulement son pointeur vers la fiche. Meme transaction.
     */
    private void nettoyerLeRegistre(Long customerId) {
        List<Long> lignes = jdbc.queryForList(
                "SELECT id FROM societes_identites WHERE fiche_type = 'customers' AND fiche_id = ?", Long.class,
                customerId);
        for (Long societeId : lignes) {
            if (peutEtreRetiree(societeId)) {
                // Droits de depart (seuls restants, le controle a ecarte tout autre droit), avant lien, capacites, identite.
                jdbc.update("DELETE FROM reglages_manager WHERE client_societe_id = ?", societeId);
                jdbc.update("DELETE FROM plafonds_client WHERE client_societe_id = ?", societeId);
                jdbc.update("DELETE FROM liens_clients WHERE client_societe_id = ?", societeId);
                jdbc.update("DELETE FROM societe_capacites WHERE societe_id = ?", societeId);
                jdbc.update("DELETE FROM societes_identites WHERE id = ?", societeId);
            }
            else {
                jdbc.update("UPDATE societes_identites SET fiche_type = NULL, fiche_id = NULL WHERE id = ?", societeId);
            }
        }
    }

    private boolean peutEtreRetiree(Long societeId) {
        Integer partenaire = jdbc.queryForObject(
                "SELECT COUNT(*) FROM societe_capacites WHERE societe_id = ? AND capacite <> 'CLIENT'", Integer.class,
                societeId);
        if (partenaire == null || partenaire > 0) {
            return false;
        }
        for (String requete : REFERENCES_SOCIETE) {
            Object[] args = requete.contains("OR nouveau") ? new Object[] {societeId, societeId}
                    : new Object[] {societeId};
            Integer n = jdbc.queryForObject(requete, Integer.class, args);
            if (n == null || n > 0) {
                return false;
            }
        }
        return true;
    }
}
