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

    /** Raison sociale du futur partenaire principal recue du Maitre ; {@code null} = non renseignee. */
    @Column(name = "partenaire_principal_raison_sociale", length = 255)
    private String partenairePrincipalRaisonSociale;

    /** E-mail du futur partenaire principal recu du Maitre ; {@code null} = non renseigne. */
    @Column(name = "partenaire_principal_email", length = 255)
    private String partenairePrincipalEmail;

    /**
     * Vrai quand le serveur peut creer la societe du partenaire principal : au premier enrolement (SIREN range passe de
     * vide a une valeur), jusqu'a ce que la creation aboutisse ; faux des qu'un SIREN non vide est remplace par un autre.
     */
    @Column(name = "creation_autorisee", nullable = false)
    private boolean creationAutorisee;

    @Column(name = "recu_a", nullable = false)
    private Instant recuA = Instant.now();
}
