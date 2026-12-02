package com.logicielpourtous.site.features.licence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** Identite unique d'une personne, cle par son adresse e-mail (minuscules), tenue par le Maitre. */
@Entity
@Table(name = "identite_compte")
@Getter
@Setter
public class IdentiteCompte {

    public enum Etat { ACTIVE, BLOQUEE }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Adresse en minuscules, unique. */
    @Column(nullable = false)
    private String email;

    @Column(name = "lldap_uid")
    private String lldapUid;

    private String nom;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Etat etat = Etat.ACTIVE;

    @Column(name = "cree_a", nullable = false)
    private Instant creeA;

    @PrePersist
    protected void onCreate() {
        if (creeA == null) {
            creeA = Instant.now();
        }
    }
}
