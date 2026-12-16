package com.logicielpourtous.site.features.licence;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.clients.CapaciteSociete;
import com.logicielpourtous.site.features.clients.CapaciteSocieteRepository;
import com.logicielpourtous.site.features.clients.TypeCapacite;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.identite.NumerosSociete;
import com.logicielpourtous.site.features.identite.SocieteIdentite;
import com.logicielpourtous.site.features.identite.SocieteIdentiteRepository;

/**
 * Designation, par le Maitre, du partenaire principal de chaque serveur (par SIREN). Le SIREN est
 * normalise puis valide (9 chiffres + cle de Luhn) avant toute ecriture ; vide ou {@code null}
 * efface la designation. Le serveur concerne tire cette valeur avec sa cle de licence.
 */
@Service
public class PartenairePrincipalMaitreService {

    private static final Logger log = LoggerFactory.getLogger(PartenairePrincipalMaitreService.class);

    /** Partenaire propose dans la liste de choix : SIREN et libelle (nom du tenant proprietaire, sinon le SIREN). */
    public record PartenaireConnu(String siren, String libelle) {
    }

    private final LicenceServeurRepository licenceServeurRepository;
    private final CapaciteSocieteRepository capaciteSocieteRepository;
    private final SocieteIdentiteRepository societeIdentiteRepository;
    private final TenantRepository tenantRepository;

    public PartenairePrincipalMaitreService(LicenceServeurRepository licenceServeurRepository,
                                            CapaciteSocieteRepository capaciteSocieteRepository,
                                            SocieteIdentiteRepository societeIdentiteRepository,
                                            TenantRepository tenantRepository) {
        this.licenceServeurRepository = licenceServeurRepository;
        this.capaciteSocieteRepository = capaciteSocieteRepository;
        this.societeIdentiteRepository = societeIdentiteRepository;
        this.tenantRepository = tenantRepository;
    }

    @Transactional
    public void definir(Long serveurId, String sirenBrut, String auteur) {
        LicenceServeur serveur = licenceServeurRepository.findById(serveurId)
                .orElseThrow(() -> new IllegalArgumentException("Serveur introuvable."));
        String siren = NumerosSociete.chiffres(sirenBrut);
        if (siren != null && !NumerosSociete.sirenValide(siren)) {
            throw new IllegalArgumentException("SIREN invalide.");
        }
        String ancien = serveur.getPartenairePrincipalSiren();
        serveur.setPartenairePrincipalSiren(siren);
        licenceServeurRepository.save(serveur);
        log.info("Partenaire principal : auteur={} serveur={} ancien={} nouveau={}", auteur, serveurId, ancien, siren);
    }

    @Transactional(readOnly = true)
    public List<PartenaireConnu> partenairesConnus() {
        List<Long> ids = capaciteSocieteRepository.findByCapacite(TypeCapacite.PARTENAIRE).stream()
                .map(CapaciteSociete::getSocieteId).distinct().toList();
        if (ids.isEmpty()) {
            return List.of();
        }
        Map<Long, String> nomsTenants = new HashMap<>();
        tenantRepository.findAll().forEach(t -> nomsTenants.put(t.getId(), t.getName()));
        return societeIdentiteRepository.findAllById(ids).stream()
                .filter(s -> s.getSiren() != null && !s.getSiren().isBlank())
                .map(s -> new PartenaireConnu(s.getSiren(), libelle(s, nomsTenants)))
                .sorted(java.util.Comparator.comparing(PartenaireConnu::libelle, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    private static String libelle(SocieteIdentite s, Map<Long, String> nomsTenants) {
        String nom = s.getProprietaireTenantId() == null ? null : nomsTenants.get(s.getProprietaireTenantId());
        return Objects.requireNonNullElse(nom == null || nom.isBlank() ? null : nom, s.getSiren());
    }
}
