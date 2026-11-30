package com.logicielpourtous.site.features.licence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * Cote serveur enrole : ce que la synchronisation des administrateurs federes a fait pour un e-mail (compte cree,
 * role ajoute). Seules ces lignes disent ce que la synchronisation a le droit de defaire ; un compte sans ligne
 * n'est jamais modifie par elle.
 */
@Entity
@Table(name = "administrateur_federe_local")
@Getter
@Setter
public class AdministrateurFedereLocal {

    @Id
    @Column(nullable = false)
    private String email;

    /** Compte cree ou promu (identifiant) : le retrait le suit meme si son adresse a change depuis. */
    @Column(name = "user_id")
    private Long userId;

    @Column(name = "compte_cree_par_synchro", nullable = false)
    private boolean compteCreeParSynchro;

    @Column(name = "role_ajoute_par_synchro", nullable = false)
    private boolean roleAjouteParSynchro;

    @Column(name = "ajoute_a")
    private Instant ajouteA;

    @PrePersist
    protected void onCreate() {
        if (ajouteA == null) {
            ajouteA = Instant.now();
        }
    }
}
