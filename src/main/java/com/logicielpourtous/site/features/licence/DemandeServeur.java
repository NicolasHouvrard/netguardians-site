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
 * Demande de nouveau serveur, deposee sur le Maitre par le partenaire principal d'un serveur ({@code RECUE},
 * {@code TRAITEE}, {@code REFUSEE}). Simple signal : aucune licence n'est ouverte par la demande, l'ADMIN Serveur cree le
 * serveur a la main apres l'avoir traitee. Le serveur demandeur ({@code licenceServeurId}) est deduit de la cle de
 * licence de l'appel, jamais d'un champ du corps.
 */
@Entity
@Table(name = "demandes_serveur", schema = "public")
@Getter
@Setter
public class DemandeServeur {

    public static final String RECUE = "RECUE";
    public static final String TRAITEE = "TRAITEE";
    public static final String REFUSEE = "REFUSEE";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "licence_serveur_id", nullable = false)
    private Long licenceServeurId;

    @Column(name = "siren", nullable = false, length = 9)
    private String siren;

    @Column(name = "raison_sociale", nullable = false)
    private String raisonSociale;

    @Column(name = "email", nullable = false)
    private String email;

    @Column(name = "motif", nullable = false, length = 1000)
    private String motif;

    @Column(name = "statut", nullable = false, length = 20)
    private String statut = RECUE;

    @Column(name = "cree_a", nullable = false)
    private Instant creeA;

    @Column(name = "traitee_par")
    private String traiteePar;

    @Column(name = "traitee_a")
    private Instant traiteeA;

    @PrePersist
    protected void onCreate() {
        if (creeA == null) {
            creeA = Instant.now();
        }
    }
}
