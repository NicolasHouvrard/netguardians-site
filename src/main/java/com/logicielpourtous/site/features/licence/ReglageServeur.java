package com.logicielpourtous.site.features.licence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** Reglages de CE serveur recus du Maitre : une seule ligne ({@code id} = 1). */
@Entity
@Table(name = "reglages_serveur")
@Getter
@Setter
public class ReglageServeur {

    public static final long ID_UNIQUE = 1L;

    @Id
    private Long id = ID_UNIQUE;

    /** SIREN du partenaire principal recu du Maitre ; {@code null} = aucun designe. */
    @Column(name = "partenaire_principal_siren", length = 9)
    private String partenairePrincipalSiren;

    @Column(name = "recu_a", nullable = false)
    private Instant recuA = Instant.now();
}
