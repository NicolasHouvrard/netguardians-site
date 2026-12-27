package com.logicielpourtous.site.features.clients;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** Un droit donne par defaut a un nouveau client (plafond et reglage du role manager). */
@Entity
@Table(name = "modele_droits_client", schema = "public")
@Getter
@NoArgsConstructor
public class ModeleDroitsClient {

    @Id
    @Column(name = "droit", nullable = false, length = 60)
    private String droit;

    public ModeleDroitsClient(String droit) {
        this.droit = droit;
    }
}
