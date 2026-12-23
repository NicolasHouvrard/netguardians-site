package com.logicielpourtous.site.features.licence;

import java.time.Instant;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.commun.ServerRole;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

/**
 * Demandes de nouveau serveur (Maitre). Le depot est reserve a un serveur ACTIF de role PARTNER, a raison de
 * {@value #MAX_OUVERTES} demandes {@code RECUE} au plus par serveur. L'ADMIN Serveur peut approuver (licence + fiche
 * serveur + partenaire principal crees d'un coup), refuser, ou marquer traitee une demande dont le serveur a ete cree a
 * la main ; le depot, lui, n'ouvre jamais de licence.
 */
@Service
public class DemandeServeurService {

    /** Demandes ouvertes (RECUE) au plus par serveur. */
    public static final int MAX_OUVERTES = 5;

    public enum Resultat { ENREGISTREE, INTERDIT, LIMITE_ATTEINTE }

    /**
     * Identifiants de la licence ouverte par l'approbation, a transmettre a qui installera la machine. Le mot de passe
     * n'est connu qu'ici (seule son empreinte est stockee) ; ce n'est pas une cle API : celle-ci naitra a l'enrolement.
     */
    public record Approbation(String login, String motDePasse) {
        @Override
        public String toString() {
            return "Approbation[login=" + login + "]";
        }
    }

    private final DemandeServeurRepository demandes;
    private final LicenceServeurRepository serveurs;
    private final CompteLicenceRepository comptes;
    private final PasswordEncoder passwordEncoder;
    private final PartenairePrincipalMaitreService partenairePrincipal;
    private final ApprobationServeur garde;

    @PersistenceContext
    private EntityManager entityManager;

    public DemandeServeurService(DemandeServeurRepository demandes, LicenceServeurRepository serveurs,
                                 CompteLicenceRepository comptes, PasswordEncoder passwordEncoder,
                                 PartenairePrincipalMaitreService partenairePrincipal, ApprobationServeur garde) {
        this.demandes = demandes;
        this.serveurs = serveurs;
        this.comptes = comptes;
        this.passwordEncoder = passwordEncoder;
        this.partenairePrincipal = partenairePrincipal;
        this.garde = garde;
    }

    @Transactional
    public Resultat enregistrer(Long serveurId, DemandeServeurValidation.Demande demande) {
        // Verrou sur la ligne du serveur : deux depots simultanes ne depassent pas ensemble le plafond.
        LicenceServeur serveur = serveurs.findWithLockById(serveurId).orElse(null);
        if (serveur == null || serveur.getStatut() != LicenceServeur.LicenceServeurStatut.ACTIF
                || serveur.getRole() != ServerRole.PARTNER) {
            return Resultat.INTERDIT;
        }
        if (demandes.countByLicenceServeurIdAndStatut(serveurId, DemandeServeur.RECUE) >= MAX_OUVERTES) {
            return Resultat.LIMITE_ATTEINTE;
        }
        DemandeServeur d = new DemandeServeur();
        d.setLicenceServeurId(serveurId);
        d.setSiren(demande.siren());
        d.setRaisonSociale(demande.raisonSociale());
        d.setEmail(demande.email());
        d.setMotif(demande.motif());
        demandes.save(d);
        return Resultat.ENREGISTREE;
    }

    /** Marque la demande traitee (l'ADMIN Serveur a cree le serveur a la main) ; aucune licence n'est ouverte ici. */
    @Transactional
    public void traiter(Long id, String auteur) {
        trancher(id, auteur, DemandeServeur.TRAITEE);
    }

    /**
     * Approuve la demande : en UNE transaction, ouvre une licence (compte a un siege) et reserve la fiche serveur PARTNER
     * correspondante, designe le demandeur comme partenaire principal puis marque la demande TRAITEE. Au moindre echec
     * rien n'est ecrit et la demande reste RECUE. La machine reelle s'enrole ensuite avec les identifiants renvoyes : son
     * premier enrolement adopte la fiche reservee (voir {@code LicenceEnrolementController}).
     */
    @Transactional
    public Approbation approuver(Long id, String auteur) {
        DemandeServeur d = demandes.findWithLockById(id)
                .orElseThrow(() -> new IllegalArgumentException("Demande introuvable."));
        if (!DemandeServeur.RECUE.equals(d.getStatut())) {
            throw new IllegalStateException("Cette demande a déjà été tranchée.");
        }
        if (!garde.approuvable(d)) {
            throw new IllegalStateException("Cette demande ne peut pas être approuvée pour le moment.");
        }
        // Un SIREN, un seul serveur principal : verrou de transaction pour que deux demandes du meme SIREN, approuvees
        // en meme temps, ne passent pas toutes les deux le controle.
        entityManager.createNativeQuery("select pg_advisory_xact_lock(hashtext('principal-siren'))").getSingleResult();
        if (serveurs.existsByPartenairePrincipalSiren(d.getSiren())) {
            throw new IllegalStateException("Ce SIREN est déjà partenaire principal d'un autre serveur.");
        }

        String login = "serveur-" + d.getSiren() + "-" + d.getId();
        if (comptes.findByLogin(login).isPresent()) {
            throw new IllegalStateException("Une licence existe déjà pour cette demande.");
        }
        String motDePasse = LicenceCles.generate();
        CompteLicence compte = new CompteLicence();
        compte.setLogin(login);
        compte.setMotDePasseHash(passwordEncoder.encode(motDePasse));
        compte.setTypeAbonnement(CompteLicence.TypeAbonnement.ILLIMITE);
        compte.setFrequence(CompteLicence.Frequence.ANNUEL);
        compte.setNombreServeursAutorises(1);
        compte.setActif(true);
        compte = comptes.save(compte);

        LicenceServeur serveur = new LicenceServeur();
        serveur.setCompteId(compte.getId());
        serveur.setRole(ServerRole.PARTNER);
        serveur.setStatut(LicenceServeur.LicenceServeurStatut.ACTIF);
        serveur = serveurs.saveAndFlush(serveur);

        partenairePrincipal.definir(serveur.getId(), d.getSiren(), d.getRaisonSociale(), d.getEmail(), auteur);

        d.setStatut(DemandeServeur.TRAITEE);
        d.setTraiteePar(auteur);
        d.setTraiteeA(Instant.now());
        demandes.save(d);
        return new Approbation(login, motDePasse);
    }

    @Transactional
    public void refuser(Long id, String auteur) {
        trancher(id, auteur, DemandeServeur.REFUSEE);
    }

    private void trancher(Long id, String auteur, String statut) {
        DemandeServeur d = demandes.findWithLockById(id)
                .orElseThrow(() -> new IllegalArgumentException("Demande introuvable."));
        if (!DemandeServeur.RECUE.equals(d.getStatut())) {
            throw new IllegalStateException("Cette demande a déjà été tranchée.");
        }
        d.setStatut(statut);
        d.setTraiteePar(auteur);
        d.setTraiteeA(Instant.now());
        demandes.save(d);
    }
}
