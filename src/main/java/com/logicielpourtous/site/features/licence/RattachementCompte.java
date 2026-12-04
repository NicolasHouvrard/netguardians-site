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

/**
 * Rattachement d'une {@link IdentiteCompte} a une societe d'un serveur enrole. Pas de relation JPA : simples ids,
 * comme {@link AdministrateurFedere}.
 */
@Entity
@Table(name = "rattachement_compte")
@Getter
@Setter
public class RattachementCompte {

    public enum Etat { EN_ATTENTE_ACCEPTATION, EN_ATTENTE_ACTIVATION, ACTIF, REFUSE, EXPIRE, SUSPENDU }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "identite_id", nullable = false)
    private Long identiteId;

    @Column(name = "licence_serveur_id", nullable = false)
    private Long licenceServeurId;

    @Column(name = "societe_id_serveur", nullable = false)
    private Long societeIdServeur;

    @Column(nullable = false)
    private String role;

    /** Libelle de la societe tel que declare par le serveur demandeur (affiche avec l'hote du serveur), peut etre nul. */
    @Column(name = "nom_societe", length = 200)
    private String nomSociete;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Etat etat = Etat.EN_ATTENTE_ACCEPTATION;

    @Column(name = "jeton_hash")
    private String jetonHash;

    @Column(name = "expire_a")
    private Instant expireA;

    @Column(name = "cree_a", nullable = false)
    private Instant creeA;

    @Column(name = "decide_a")
    private Instant decideA;

    @PrePersist
    protected void onCreate() {
        if (creeA == null) {
            creeA = Instant.now();
        }
    }
}
