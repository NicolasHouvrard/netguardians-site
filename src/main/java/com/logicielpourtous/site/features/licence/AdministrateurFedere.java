package com.logicielpourtous.site.features.licence;

import java.time.Instant;
import java.util.HashSet;
import java.util.Set;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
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

    /** Portee : ids des {@link LicenceServeur} concernes ; ensemble vide = tous les serveurs du compte. */
    @ElementCollection
    @CollectionTable(name = "administrateur_federe_serveur", joinColumns = @JoinColumn(name = "administrateur_id"))
    @Column(name = "licence_serveur_id")
    private Set<Long> serveurIds = new HashSet<>();

    @PrePersist
    protected void onCreate() {
        if (ajouteA == null) {
            ajouteA = Instant.now();
        }
    }
}
