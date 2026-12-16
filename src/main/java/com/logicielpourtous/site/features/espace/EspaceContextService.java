package com.logicielpourtous.site.features.espace;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.clients.FicheAcces;
import com.logicielpourtous.site.features.customers.Customer;
import com.logicielpourtous.site.features.customers.CustomerRepository;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Service;

@Service
public class EspaceContextService {

    private final CustomerRepository customerRepository;
    private final FicheAcces ficheAcces;

    public EspaceContextService(CustomerRepository customerRepository, FicheAcces ficheAcces) {
        this.customerRepository = customerRepository;
        this.ficheAcces = ficheAcces;
    }

    public Customer loadCustomer(CustomUserDetails userDetails, HttpSession session) {
        boolean isInternal = userDetails.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN")
                            || a.getAuthority().equals("ROLE_USER"));
        if (isInternal && session != null) {
            Long viewId = (Long) session.getAttribute("portalViewClientId");
            if (viewId != null) {
                // Le personnel interne n'affiche que les fiches de son perimetre ; sinon, meme reponse qu'une fiche
                // inconnue.
                if (!ficheAcces.peutLire(viewId)) {
                    throw new PortalNotLinkedException();
                }
                return customerRepository.findById(viewId).orElseThrow(PortalNotLinkedException::new);
            }
        }
        Long customerId = userDetails.getCustomerId();
        if (customerId == null) throw new PortalNotLinkedException();
        return customerRepository.findById(customerId).orElseThrow(PortalNotLinkedException::new);
    }
}
