package com.logicielpourtous.site.features.customers;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.logicielpourtous.site.features.customers.Customer;

@Repository
public interface CustomerRepository extends JpaRepository<Customer, Long>, JpaSpecificationExecutor<Customer> {
    Optional<Customer> findByEmail(String email);

    @Query("SELECT c FROM Customer c WHERE c.isCustomer = true ORDER BY c.companyName ASC")
    List<Customer> findCustomers();

    /**
     * Fiches parmi une liste d'identifiants, filtrees par un fragment de nom, de contact ou d'e-mail (vide : toutes).
     * La liste passe en UN seul parametre tableau ({@code = ANY}) : aucune limite de parametres, meme pour un tres
     * grand perimetre.
     */
    @Query(value = """
            SELECT c.* FROM customers c
            WHERE c.id = ANY (:ids)
              AND (:q = '' OR LOWER(c.companyname) LIKE LOWER(CONCAT('%', :q, '%'))
                   OR LOWER(c.contactname) LIKE LOWER(CONCAT('%', :q, '%'))
                   OR LOWER(c.email)       LIKE LOWER(CONCAT('%', :q, '%')))
            ORDER BY c.companyname ASC
            """, nativeQuery = true)
    List<Customer> rechercherParmi(@Param("ids") Long[] ids, @Param("q") String q);
}
