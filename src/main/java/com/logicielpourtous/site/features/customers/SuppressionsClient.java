package com.logicielpourtous.site.features.customers;

import java.util.List;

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

    SuppressionsClient(ComptesDesContacts comptes, ContactRepository contactRepository,
            SiteRepository siteRepository, CustomerRepository customerRepository) {
        this.comptes = comptes;
        this.contactRepository = contactRepository;
        this.siteRepository = siteRepository;
        this.customerRepository = customerRepository;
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

    /** Faux (rien supprime) si un compte des contacts de la fiche n'est pas gerable. */
    @Transactional
    public boolean supprimerFiche(Long customerId, boolean adminRequis) {
        if (!comptes.supprimerLesComptes(contactRepository.findByCustomerId(customerId), customerId, adminRequis)) {
            return false;
        }
        customerRepository.deleteById(customerId);
        customerRepository.flush();
        return true;
    }
}
