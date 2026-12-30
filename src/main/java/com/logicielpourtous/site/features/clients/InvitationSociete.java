package com.logicielpourtous.site.features.clients;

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
 * Invitation d'une personne a rejoindre une societe, avec la societe ET le tenant de celui qui invite. Pas de relation
 * JPA : simples ids. Seule l'empreinte du jeton est conservee ; elle est retiree des que l'invitation est decidee.
 */
@Entity
@Table(name = "invitation_societe")
@Getter
@Setter
public class InvitationSociete {

    public enum Etat { EN_ATTENTE, ACCEPTEE, REFUSEE, EXPIREE, ANNULEE }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "societe_id", nullable = false)
    private Long societeId;

    @Column(name = "tenant_id", nullable = false)
    private Long tenantId;

    /** Adresse normalisee. */
    @Column(nullable = false, length = 320)
    private String email;

    @Column(length = 200)
    private String nom;

    /** {@code ROLE_CLIENT} ou {@code ROLE_GESTIONNAIRE}. */
    @Column(nullable = false, length = 50)
    private String role;

    @Column(name = "invite_par_user_id")
    private Long inviteParUserId;

    @Column(name = "jeton_hash")
    private String jetonHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Etat etat = Etat.EN_ATTENTE;

    @Column(name = "expire_a", nullable = false)
    private Instant expireA;

    @Column(name = "cree_a", nullable = false)
    private Instant creeA;

    @Column(name = "decide_a")
    private Instant decideA;

    @Column(name = "dernier_envoi_a")
    private Instant dernierEnvoiA;

    @PrePersist
    protected void onCreate() {
        if (creeA == null) {
            creeA = Instant.now();
        }
    }
}
