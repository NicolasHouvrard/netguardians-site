package com.logicielpourtous.site.features.licence;

import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.logicielpourtous.site.features.commun.AdressesEmail;

/**
 * {@code GET /api/licence/administrateurs} : les e-mails administrateurs federes du compte de
 * l'appelant. L'appelant est resolu depuis le principal ({@code Long}) pose par {@link
 * LicenceApiKeyAuthFilter}, jamais depuis la requete ; tout {@link LicenceServeur} {@code ACTIF}
 * peut appeler. Un administrateur limite a certains serveurs n'est renvoye qu'a ceux-la. Liste vide si la case {@code administrateursFederes} du serveur est decochee.
 */
@RestController
@RequestMapping("/api/licence")
public class AdministrateursController {

    private static final Logger log = LoggerFactory.getLogger(AdministrateursController.class);

    private final LicenceServeurRepository licenceServeurRepository;
    private final AdministrateurFedereRepository administrateurFedereRepository;

    public AdministrateursController(LicenceServeurRepository licenceServeurRepository,
                                     AdministrateurFedereRepository administrateurFedereRepository) {
        this.licenceServeurRepository = licenceServeurRepository;
        this.administrateurFedereRepository = administrateurFedereRepository;
    }

    @GetMapping("/administrateurs")
    public ResponseEntity<Map<String, Object>> administrateurs() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        Object principal = authentication == null ? null : authentication.getPrincipal();
        if (!(principal instanceof Long serveurId)) {
            log.warn("Appel licence refuse : principal inattendu");
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        LicenceServeur serveur = licenceServeurRepository.findById(serveurId).orElse(null);
        if (serveur == null || serveur.getStatut() != LicenceServeur.LicenceServeurStatut.ACTIF) {
            log.warn("Appel licence refuse : appelant {} n'est pas un serveur actif", serveurId);
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        List<String> emails = serveur.isAdministrateursFederes()
                ? administrateurFedereRepository.findEmailsByCompteIdEtServeurId(serveur.getCompteId(), serveur.getId())
                        .stream()
                        // Meme regle que le serveur lecteur : une entree hors regle est ecartee, les autres restent.
                        .map(AdressesEmail::normaliser)
                        .flatMap(java.util.Optional::stream)
                        .distinct()
                        .sorted()
                        .toList()
                : List.of();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(Map.of("version", version(emails), "administrateurs", emails));
    }

    /** Nombre positif (63 bits) stable, derive du contenu trie : change des que la liste change. */
    static long version(List<String> emailsTries) {
        long h = 1125899906842597L;
        for (String email : emailsTries) {
            for (int i = 0; i < email.length(); i++) {
                h = 31 * h + email.charAt(i);
            }
            h = 31 * h + '\n';
        }
        return h & Long.MAX_VALUE;
    }
}
