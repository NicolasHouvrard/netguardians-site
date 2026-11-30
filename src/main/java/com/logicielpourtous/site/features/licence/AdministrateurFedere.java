package com.logicielpourtous.site.features.licence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * Un e-mail administrateur federe d'un {@link CompteLicence} : tenu par le Maitre, relu par les
 * serveurs enroles du compte. Pas de relation JPA vers le compte (simple id, comme {@link
 * LicenceServeur#getCompteId()}).
 */
@Entity
@Table(name = "administrateur_federe")
@Getter
@Setter
public class AdministrateurFedere {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "compte_licence_id", nullable = false)
    private Long compteLicenceId;

    @Column(nullable = false)
    private String email;

    @Column(name = "ajoute_par")
    private String ajoutePar;

    @Column(name = "ajoute_a")
    private Instant ajouteA;

    @PrePersist
    protected void onCreate() {
        if (ajouteA == null) {
            ajouteA = Instant.now();
        }
    }
}
