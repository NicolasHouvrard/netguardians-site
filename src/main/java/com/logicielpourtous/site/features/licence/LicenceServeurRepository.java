package com.logicielpourtous.site.features.licence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.logicielpourtous.site.features.commun.ServerRole;

import jakarta.persistence.LockModeType;

public interface LicenceServeurRepository extends JpaRepository<LicenceServeur, Long> {

    /** Cle d'idempotence : retrouve l'installation existante pour ne pas consommer un 2e siege. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<LicenceServeur> findByCompteIdAndIdentifiantInstallationStable(Long compteId,
                                                                            String identifiantInstallationStable);

    List<LicenceServeur> findByCompteId(Long compteId);

    /** Tous les {@link LicenceServeur} (tout compte confondu) a ce statut — utilise par {@code
     * DeploiementScheduler} (Task 4) pour reveiller l'Agent de chaque installation {@code ACTIF}. */
    List<LicenceServeur> findByStatut(LicenceServeur.LicenceServeurStatut statut);

    /**
     * Les {@code LicenceServeur} {@code CLIENT} du compte PAS ENCORE notifies au {@code PARTNER}
     * (Task 6, {@code GET /api/licence/nouveaux-serveurs}) : nouvelles installations jamais vues, ET
     * revocations pas encore propagees (meme colonne, voir {@link LicenceServeur#isNotifiePartenaire()}).
     */
    List<LicenceServeur> findByCompteIdAndRoleAndNotifiePartenaireFalse(Long compteId, ServerRole role);

    long countByCompteIdAndStatut(Long compteId, LicenceServeur.LicenceServeurStatut statut);

    /** Decompte des sieges d'un compte dont le principal est gratuit : tous les ACTIF sauf ceux de ce role. */
    long countByCompteIdAndStatutAndRoleNot(Long compteId, LicenceServeur.LicenceServeurStatut statut, ServerRole role);

    boolean existsByCompteIdAndRoleAndStatut(Long compteId, ServerRole role, LicenceServeur.LicenceServeurStatut statut);

    /**
     * Verrou pessimiste : deux echanges concurrents avec le meme code ne peuvent pas obtenir
     * chacun une cle (le 2e attend le 1er, puis trouve {@code codeEnrolementUtilise=true}).
     * A appeler dans une transaction.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<LicenceServeur> findByCodeEnrolement(String codeEnrolement);

    /** Lecture avec verrou d'ecriture de la ligne du serveur (serialise les depots de demandes d'un meme serveur). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<LicenceServeur> findWithLockById(Long id);

    Optional<LicenceServeur> findByCleApiHash(String cleApiHash);

    /**
     * Serveur reserve par l'approbation d'une demande : cree sur le Maitre avant que la machine existe, donc sans
     * identifiant d'installation ni cle API, quel que soit son statut (une fiche revoquee reste une reservation revoquee).
     * Le premier enrolement du compte l'adopte.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<LicenceServeur> findFirstByCompteIdAndIdentifiantInstallationStableIsNullAndCleApiHashIsNull(Long compteId);

    /** Un autre serveur ACTIF porte-t-il deja ce SIREN comme partenaire principal ? (un SIREN, un serveur actif) */
    boolean existsByPartenairePrincipalSirenAndIdNotAndStatut(String siren, Long id, LicenceServeur.LicenceServeurStatut statut);

    boolean existsByOidcClientIdAndIdNot(String oidcClientId, Long id);

    /**
     * Ecrit les seules trois colonnes du partenaire principal (une revocation validee en parallele n'est pas annulee par
     * l'ecriture de la ligne entiere). A appeler apres {@link #findWithLockById}, dans la meme transaction.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update LicenceServeur s set s.partenairePrincipalSiren = :siren, "
            + "s.partenairePrincipalRaisonSociale = :raison, s.partenairePrincipalEmail = :email where s.id = :id")
    int ecrirePartenairePrincipal(@Param("id") Long id, @Param("siren") String siren, @Param("raison") String raison,
                                  @Param("email") String email);

    /**
     * Revoque la fiche et la remet a notifier au partenaire, en ne touchant QUE ces deux colonnes (une ecriture validee en
     * parallele sur d'autres colonnes n'est pas ecrasee). A appeler apres {@link #findWithLockById}.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update LicenceServeur s set s.statut = com.logicielpourtous.site.features.licence.LicenceServeur$LicenceServeurStatut.REVOQUE, "
            + "s.notifiePartenaire = false where s.id = :id")
    int revoquer(@Param("id") Long id);

    /**
     * Enregistre la date de lecture du partenaire principal en ne touchant QUE cette colonne : une
     * designation faite entre-temps n'est pas ecrasee par une ancienne valeur chargee en memoire.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update LicenceServeur s set s.partenairePrincipalLuA = :quand where s.id = :id")
    int marquerPartenairePrincipalLu(@Param("id") Long id, @Param("quand") java.time.Instant quand);
}
