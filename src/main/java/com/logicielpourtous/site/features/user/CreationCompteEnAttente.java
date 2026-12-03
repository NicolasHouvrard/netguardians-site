package com.logicielpourtous.site.features.user;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

/**
 * Serveur enrole : demande de creation de compte que la personne doit encore accepter (identite deja connue du
 * Maitre), reperee par l'identifiant du rattachement rendu par le Maitre. Supprimee quand le Maitre la donne acceptee
 * (le compte local est alors cree), refusee, expiree ou inconnue.
 */
@Entity
@Table(name = "creation_compte_en_attente", schema = "public")
public class CreationCompteEnAttente {

    @Id
    @Column(name = "rattachement_id")
    private Long rattachementId;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String email;

    @Column(columnDefinition = "TEXT")
    private String nom;

    @Column(name = "societe_id")
    private Long societeId;

    @Column(columnDefinition = "TEXT")
    private String role;

    @Column(name = "cree_a", nullable = false)
    private LocalDateTime creeA;

    protected CreationCompteEnAttente() {
    }

    public CreationCompteEnAttente(Long rattachementId, String email, String nom, Long societeId, String role) {
        this.rattachementId = rattachementId;
        this.email = email;
        this.nom = nom;
        this.societeId = societeId;
        this.role = role;
    }

    @PrePersist
    protected void onCreate() {
        if (creeA == null) {
            creeA = LocalDateTime.now();
        }
    }

    public Long getRattachementId() { return rattachementId; }
    public String getEmail() { return email; }
    public String getNom() { return nom; }
    public Long getSocieteId() { return societeId; }
    public String getRole() { return role; }
    public LocalDateTime getCreeA() { return creeA; }
}
