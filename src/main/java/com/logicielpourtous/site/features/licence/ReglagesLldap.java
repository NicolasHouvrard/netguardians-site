package com.logicielpourtous.site.features.licence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * Ligne unique (id = 1) des reglages de l'annuaire lldap (voir {@code V42__reglages_lldap.sql}).
 * {@code servicePassword} contient le mot de passe DEJA CHIFFRE ; le {@code toString} ne montre aucune valeur.
 */
@Entity
@Table(name = "reglages_lldap", schema = "public")
@Getter
@Setter
public class ReglagesLldap {

    public static final long ID_UNIQUE = 1L;

    @Id
    private Long id = ID_UNIQUE;

    @Column(name = "url", length = 300)
    private String url;

    @Column(name = "service_user", length = 200)
    private String serviceUser;

    /** Chiffre (AES, cle de l'application). Longueurs declarees : hbm2ddl=update realigne sinon les colonnes en 255. */
    @Column(name = "service_password", columnDefinition = "text")
    private String servicePassword;

    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "modifie_par", length = 200)
    private String modifiePar;

    @Column(name = "modifie_a", nullable = false)
    private Instant modifieA = Instant.now();

    @Override
    public String toString() {
        return "ReglagesLldap[id=" + id + ", version=" + version + "]";
    }
}
