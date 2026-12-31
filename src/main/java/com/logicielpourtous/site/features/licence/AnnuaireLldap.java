package com.logicielpourtous.site.features.licence;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Conditional;
import org.springframework.stereotype.Component;

import com.logicielpourtous.site.features.commun.AnnuaireIdentites;
import com.logicielpourtous.site.features.commun.AnnuaireIndisponibleException;
import com.logicielpourtous.site.features.commun.SurMaitre;
import com.logicielpourtous.site.features.licence.ConfigurationLldap.Effectif;

/**
 * Annuaire des identites du Maitre, rechargeable a chaud : toujours present sur le Maitre, il suit les reglages de
 * {@link ConfigurationLldap}. Le client lldap est reconstruit quand la version ou le contenu des reglages change
 * (jamais a chaque appel) ; non configure ou adresse invalide, il est indisponible ({@link #disponible()} faux, les
 * operations levent {@link AnnuaireIndisponibleException}) sans jamais empecher le demarrage. Aucune valeur de
 * configuration n'est journalisee.
 */
@Component
@Conditional(SurMaitre.class)
@EnableConfigurationProperties(LldapProperties.class)
class AnnuaireLldap implements AnnuaireIdentites {

    private static final Logger LOG = LoggerFactory.getLogger(AnnuaireLldap.class);

    /** Client construit pour une version et un contenu donnes ; {@code client} nul : indisponible. */
    private record Etat(long version, Optional<Effectif> reglages, LldapClient client) {
    }

    private final ConfigurationLldap configuration;
    private final Function<Effectif, LldapClient> fabrique;
    private volatile Etat etat;

    @org.springframework.beans.factory.annotation.Autowired
    AnnuaireLldap(ConfigurationLldap configuration, LldapProperties proprietes) {
        this(configuration, proprietes, e -> new LldapClient(e.url(), e.utilisateur(), e.motDePasse(),
                proprietes.getDelaiConnexionMs(), proprietes.getDelaiLectureMs()));
    }

    AnnuaireLldap(ConfigurationLldap configuration, LldapProperties proprietes, Function<Effectif, LldapClient> fabrique) {
        this.configuration = configuration;
        this.fabrique = fabrique;
    }

    @Override
    public boolean disponible() {
        return courant() != null;
    }

    @Override
    public Optional<IdentiteAnnuaire> chercher(String email) throws AnnuaireIndisponibleException {
        return indispensable().chercher(email);
    }

    @Override
    public IdentiteAnnuaire creer(String email, String nom) throws AnnuaireIndisponibleException {
        return indispensable().creer(email, nom);
    }

    @Override
    public boolean envoyerInvitation(String email) throws AnnuaireIndisponibleException {
        return indispensable().envoyerInvitation(email);
    }

    private LldapClient indispensable() throws AnnuaireIndisponibleException {
        LldapClient client = courant();
        if (client == null) {
            throw new AnnuaireIndisponibleException("Annuaire non configure");
        }
        return client;
    }

    /** Client a jour des reglages, {@code null} si indisponible. */
    private LldapClient courant() {
        Optional<Effectif> reglages = configuration.effectif();
        long version = configuration.version();
        Etat e = etat;
        if (e != null && e.version() == version && Objects.equals(e.reglages(), reglages)) {
            return e.client();
        }
        synchronized (this) {
            e = etat;
            if (e != null && e.version() == version && Objects.equals(e.reglages(), reglages)) {
                return e.client();
            }
            LldapClient client = null;
            if (reglages.isPresent()) {
                try {
                    client = fabrique.apply(reglages.get());
                } catch (IllegalArgumentException invalide) {
                    // Message volontairement omis : l'adresse peut porter des identifiants.
                    LOG.warn("Annuaire lldap indisponible : adresse invalide dans les reglages");
                }
            }
            etat = new Etat(version, reglages, client);
            return client;
        }
    }
}
