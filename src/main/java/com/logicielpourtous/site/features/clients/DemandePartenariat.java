package com.logicielpourtous.site.features.clients;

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
 * Demande d'ouverture d'un partenaire ({@code EN_ATTENTE}, {@code ACCEPTEE}, {@code REFUSEE}). {@code source} vaut
 * {@code CLIENT} (une société cliente), {@code PRINCIPAL} (saisie par le partenaire principal) ou {@code PUBLIC}
 * (prévue, jamais créée aujourd'hui).
 */
@Entity
@Table(name = "demandes_partenariat", schema = "public")
@Getter
@Setter
public class DemandePartenariat {

    static final String SOURCE_CLIENT = "CLIENT";
    static final String SOURCE_PRINCIPAL = "PRINCIPAL";
    static final String EN_ATTENTE = "EN_ATTENTE";
    static final String ACCEPTEE = "ACCEPTEE";
    static final String REFUSEE = "REFUSEE";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "source", nullable = false, length = 20)
    private String source;

    @Column(name = "societe_demandeuse_id")
    private Long societeDemandeuseId;

    @Column(name = "siren", nullable = false, length = 9)
    private String siren;

    @Column(name = "raison_sociale", nullable = false)
    private String raisonSociale;

    @Column(name = "email", nullable = false)
    private String email;

    @Column(name = "nom_contact", nullable = false)
    private String nomContact;

    @Column(name = "statut", nullable = false, length = 20)
    private String statut;

    @Column(name = "motif_refus", length = 1000)
    private String motifRefus;

    @Column(name = "cree_a", nullable = false)
    private Instant creeA;

    @Column(name = "tranche_a")
    private Instant trancheA;

    @Column(name = "tranche_par")
    private String tranchePar;

    @PrePersist
    protected void onCreate() {
        if (creeA == null) {
            creeA = Instant.now();
        }
    }
}
