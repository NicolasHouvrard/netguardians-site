package com.logicielpourtous.site.features.clients;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.identite.SocieteIdentite;
import com.logicielpourtous.site.features.identite.SocieteIdentiteRepository;
import com.logicielpourtous.site.features.licence.ReglageServeur;
import com.logicielpourtous.site.features.licence.ReglageServeurRepository;

/** Rattache une societe cliente a son unique partenaire referent, et porte le partenaire par defaut du serveur. */
@Service
public class PartenaireReferentService {

    static final String ORIGINE_PARTENAIRE = "PARTENAIRE";
    static final String ORIGINE_INSCRIPTION = "INSCRIPTION";

    private static final Logger log = LoggerFactory.getLogger(PartenaireReferentService.class);
    private static final long INTERVALLE_AVERTISSEMENT_MS = Duration.ofMinutes(1).toMillis();

    private final LienClientRepository liens;
    private final CapaciteSocieteRepository capacites;
    private final SocieteIdentiteRepository registre;
    private final ReglageServeurRepository reglages;
    private final String partenaireDefautConfigure;
    private final SocieteGlobaleService societeGlobale;
    private final AtomicLong dernierAvertissement = new AtomicLong(0);
    /** Droits de depart d'un client ; {@code null} quand le service est construit a la main (tests unitaires). */
    private final DroitsParDefautClient droitsParDefaut;

    /**
     * Usage hors Spring et tests : le role de serveur est celui par defaut (MASTER), donc une societe globale
     * eventuelle serait prise en compte comme sur le Maitre.
     */
    PartenaireReferentService(LienClientRepository liens, CapaciteSocieteRepository capacites,
            SocieteIdentiteRepository registre, ReglageServeurRepository reglages, String partenaireDefautConfigure) {
        this(liens, capacites, registre, reglages, partenaireDefautConfigure,
                new SocieteGlobaleService(capacites, liens, registre, new com.logicielpourtous.site.features.commun.ServerRoleProperties()));
    }

    /** Sans droits de depart de client (tests qui construisent le service a la main). */
    public PartenaireReferentService(LienClientRepository liens, CapaciteSocieteRepository capacites,
            SocieteIdentiteRepository registre, ReglageServeurRepository reglages, String partenaireDefautConfigure,
            SocieteGlobaleService societeGlobale) {
        this(liens, capacites, registre, reglages, partenaireDefautConfigure, societeGlobale, null);
    }

    @Autowired
    public PartenaireReferentService(LienClientRepository liens, CapaciteSocieteRepository capacites,
            SocieteIdentiteRepository registre, ReglageServeurRepository reglages,
            @Value("${app.clients.partenaire-defaut-societe-id:}") String partenaireDefautConfigure,
            SocieteGlobaleService societeGlobale, DroitsParDefautClient droitsParDefaut) {
        this.droitsParDefaut = droitsParDefaut;
        this.societeGlobale = societeGlobale;
        this.liens = liens;
        this.capacites = capacites;
        this.registre = registre;
        this.reglages = reglages;
        this.partenaireDefautConfigure = partenaireDefautConfigure;
    }

    /**
     * Rattache le client au partenaire (origine : {@code PARTENAIRE} ou {@code INSCRIPTION}) et lui accorde la
     * capacite CLIENT si absente. Toutes les verifications precedent la premiere ecriture.
     */
    @Transactional
    public LienClient rattacher(Long clientSocieteId, Long partenaireSocieteId, String origine) {
        if (clientSocieteId == null || partenaireSocieteId == null) {
            throw new IllegalArgumentException("Le client et le partenaire doivent etre renseignes.");
        }
        if (!ORIGINE_PARTENAIRE.equals(origine) && !ORIGINE_INSCRIPTION.equals(origine)) {
            throw new IllegalArgumentException("Origine invalide : " + origine + " (valeurs permises : "
                    + ORIGINE_PARTENAIRE + ", " + ORIGINE_INSCRIPTION + ").");
        }
        // La societe globale n'est jamais cliente ; elle peut etre referente (racine) si elle porte la capacite
        // PARTENAIRE, verifiee plus bas comme pour tout partenaire.
        if (capacites.existsBySocieteIdAndCapacite(clientSocieteId, TypeCapacite.GLOBALE)) {
            throw new IllegalArgumentException("La société globale ne peut pas être cliente.");
        }
        if (clientSocieteId.equals(partenaireSocieteId)) {
            throw new IllegalArgumentException("Un partenaire ne peut pas etre son propre referent.");
        }
        if (!capacites.existsBySocieteIdAndCapacite(partenaireSocieteId, TypeCapacite.PARTENAIRE)) {
            throw new IllegalArgumentException("La societe " + partenaireSocieteId + " n'a pas la capacite PARTENAIRE.");
        }
        if (liens.findByClientSocieteId(clientSocieteId).isPresent()) {
            throw new IllegalStateException("Le client " + clientSocieteId
                    + " est deja rattache ; un changement de partenaire suit la procedure dediee.");
        }
        if (!capacites.existsBySocieteIdAndCapacite(clientSocieteId, TypeCapacite.CLIENT)) {
            CapaciteSociete capacite = new CapaciteSociete();
            capacite.setSocieteId(clientSocieteId);
            capacite.setCapacite(TypeCapacite.CLIENT);
            capacites.save(capacite);
        }
        LienClient lien = new LienClient();
        lien.setClientSocieteId(clientSocieteId);
        lien.setPartenaireSocieteId(partenaireSocieteId);
        lien.setOrigine(origine);
        LienClient enregistre = liens.save(lien);
        // Droits de depart d'un client (ajout seul, idempotent) : couvre creation par le partenaire et inscription.
        if (droitsParDefaut != null) {
            droitsParDefaut.accorder(clientSocieteId);
        }
        return enregistre;
    }

    /**
     * Societe partenaire par defaut. Sur le Maitre, la societe globale designee l'emporte ; sinon, reglage {@code app.clients.partenaire-defaut-societe-id} present : il est
     * prioritaire et doit designer une societe PARTENAIRE (sinon erreur de configuration). Reglage absent ou vide :
     * SIREN recu du Maitre (societe du registre avec capacite PARTENAIRE, sans repli si non resolu) ; sinon repli sur l'unique societe portant la capacite PARTENAIRE ; zero ou plusieurs partenaires leve
     * {@link PartenaireDefautAbsentException}.
     */
    @Transactional(readOnly = true, noRollbackFor = PartenaireDefautAbsentException.class)
    public Long partenaireDefaut() {
        // Sur le Maitre, la societe globale designee est le partenaire par defaut.
        Optional<Long> globale = societeGlobale.societeGlobaleSurMaitre();
        if (globale.isPresent()) {
            return globale.get();
        }
        String brut = partenaireDefautConfigure == null ? "" : partenaireDefautConfigure.trim();
        if (brut.isEmpty()) {
            Optional<String> siren = sirenRecu();
            if (siren.isPresent()) {
                return resoudreSiren(siren.get()).orElseThrow(() -> {
                    avertirUneFoisParMinute();
                    return new PartenaireDefautAbsentException("Le partenaire principal designe par le Maitre (SIREN "
                            + siren.get() + ") n'existe pas sur ce serveur ou n'a pas la capacite PARTENAIRE.");
                });
            }
            return uniquePartenaire();
        }
        Long id;
        try {
            id = Long.valueOf(brut);
        } catch (NumberFormatException e) {
            throw new PartenaireDefautAbsentException("Le partenaire par defaut configure n'est pas un identifiant : " + brut);
        }
        if (!capacites.existsBySocieteIdAndCapacite(id, TypeCapacite.PARTENAIRE)) {
            throw new PartenaireDefautAbsentException("La societe " + id
                    + " designee comme partenaire par defaut n'a pas la capacite PARTENAIRE.");
        }
        return id;
    }

    /**
     * Vrai si le partenaire principal de ce serveur est DESIGNE : societe globale sur le Maitre, reglage local
     * {@code app.clients.partenaire-defaut-societe-id}, ou SIREN recu du Maitre. Faux quand {@link #partenaireDefaut()}
     * ne le trouve que par repli sur l'« unique partenaire » : creer un second partenaire le ferait alors disparaitre.
     */
    @Transactional(readOnly = true)
    public boolean principalEstDesigne() {
        if (societeGlobale.societeGlobaleSurMaitre().isPresent()) {
            return true;
        }
        String brut = partenaireDefautConfigure == null ? "" : partenaireDefautConfigure.trim();
        return !brut.isEmpty() || sirenRecu().isPresent();
    }

    /**
     * SIREN du partenaire principal recu du Maitre quand il ne designe aucun partenaire utilisable sur ce serveur
     * (et qu'aucun reglage local ne prime) ; vide sinon.
     */
    @Transactional(readOnly = true)
    public Optional<String> sirenAttenduNonResolu() {
        String brut = partenaireDefautConfigure == null ? "" : partenaireDefautConfigure.trim();
        if (!brut.isEmpty()) {
            return Optional.empty();
        }
        return sirenRecu().filter(siren -> resoudreSiren(siren).isEmpty());
    }

    private Optional<String> sirenRecu() {
        return reglages.findById(ReglageServeur.ID_UNIQUE)
                .map(ReglageServeur::getPartenairePrincipalSiren)
                .map(String::trim)
                .filter(s -> !s.isEmpty());
    }

    private Optional<Long> resoudreSiren(String siren) {
        return registre.findBySiren(siren).map(SocieteIdentite::getId)
                .filter(id -> capacites.existsBySocieteIdAndCapacite(id, TypeCapacite.PARTENAIRE));
    }

    private void avertirUneFoisParMinute() {
        long maintenant = System.currentTimeMillis();
        long dernier = dernierAvertissement.get();
        if (maintenant - dernier >= INTERVALLE_AVERTISSEMENT_MS && dernierAvertissement.compareAndSet(dernier, maintenant)) {
            log.warn("Le partenaire principal designe par le Maitre n'est pas resolu sur ce serveur"
                    + " (societe absente ou sans capacite PARTENAIRE).");
        }
    }

    private Long uniquePartenaire() {
        java.util.Set<Long> partenaires = new java.util.LinkedHashSet<>();
        for (CapaciteSociete c : capacites.findByCapacite(TypeCapacite.PARTENAIRE)) {
            partenaires.add(c.getSocieteId());
        }
        if (partenaires.isEmpty()) {
            throw new PartenaireDefautAbsentException("Aucun partenaire par defaut n'est configure"
                    + " (app.clients.partenaire-defaut-societe-id) et aucun partenaire n'existe pour s'y substituer.");
        }
        if (partenaires.size() > 1) {
            throw new PartenaireDefautAbsentException("Aucun partenaire par defaut n'est configure"
                    + " (app.clients.partenaire-defaut-societe-id) et plusieurs partenaires existent : "
                    + "le choix est ambigu.");
        }
        return partenaires.iterator().next();
    }

    /** Rattache le client au partenaire par defaut (origine {@code INSCRIPTION}) ; aucun lien si pas de defaut. */
    @Transactional
    public LienClient rattacherAuDefaut(Long clientSocieteId) {
        return rattacher(clientSocieteId, partenaireDefaut(), ORIGINE_INSCRIPTION);
    }
}
