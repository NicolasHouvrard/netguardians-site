package com.logicielpourtous.site.features.clients;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Rattache une societe cliente a son unique partenaire referent, et porte le partenaire par defaut du serveur. */
@Service
public class PartenaireReferentService {

    static final String ORIGINE_PARTENAIRE = "PARTENAIRE";
    static final String ORIGINE_INSCRIPTION = "INSCRIPTION";

    private final LienClientRepository liens;
    private final CapaciteSocieteRepository capacites;
    private final String partenaireDefautConfigure;

    public PartenaireReferentService(LienClientRepository liens, CapaciteSocieteRepository capacites,
            @Value("${app.clients.partenaire-defaut-societe-id:}") String partenaireDefautConfigure) {
        this.liens = liens;
        this.capacites = capacites;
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
        return liens.save(lien);
    }

    /**
     * Societe partenaire par defaut. Reglage {@code app.clients.partenaire-defaut-societe-id} present : il est
     * prioritaire et doit designer une societe PARTENAIRE (sinon erreur de configuration). Reglage absent ou vide :
     * repli sur l'unique societe portant la capacite PARTENAIRE ; zero ou plusieurs partenaires leve
     * {@link PartenaireDefautAbsentException}.
     */
    @Transactional(readOnly = true)
    public Long partenaireDefaut() {
        String brut = partenaireDefautConfigure == null ? "" : partenaireDefautConfigure.trim();
        if (brut.isEmpty()) {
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
