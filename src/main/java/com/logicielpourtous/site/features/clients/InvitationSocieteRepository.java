package com.logicielpourtous.site.features.clients;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface InvitationSocieteRepository extends JpaRepository<InvitationSociete, Long> {

    Optional<InvitationSociete> findByJetonHash(String jetonHash);

    long countBySocieteIdAndEtat(Long societeId, InvitationSociete.Etat etat);

    /** Invitations creees par une personne apres {@code limite} (plafond horaire, compte en base). */
    long countByInviteParUserIdAndCreeAAfter(Long inviteParUserId, Instant limite);

    List<InvitationSociete> findBySocieteIdAndTenantIdAndEtatOrderByCreeADesc(
            Long societeId, Long tenantId, InvitationSociete.Etat etat);

    /** L'adresse doit deja etre normalisee (minuscules) : les invitations sont enregistrees ainsi. */
    Optional<InvitationSociete> findBySocieteIdAndEmailAndEtat(Long societeId, String email, InvitationSociete.Etat etat);

    /**
     * Decision en une seule ecriture conditionnelle : l'invitation passe de {@code attendu} a {@code decision} seulement
     * si elle porte encore ce jeton et n'a pas expire ; le jeton est retire (usage unique).
     *
     * @return 1 si la decision est enregistree, 0 sinon (deja decidee, expiree, jeton remplace)
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query("update InvitationSociete i set i.etat = :decision, i.decideA = :maintenant, i.jetonHash = null "
            + "where i.id = :id and i.jetonHash = :jetonHash and i.etat = :attendu and i.expireA > :maintenant")
    int decider(@Param("id") Long id, @Param("jetonHash") String jetonHash,
                @Param("attendu") InvitationSociete.Etat attendu, @Param("decision") InvitationSociete.Etat decision,
                @Param("maintenant") Instant maintenant);

    /** Passe a {@code expire} les invitations {@code attente} dont l'echeance est depassee, jeton retire. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query("update InvitationSociete i set i.etat = :expire, i.decideA = :maintenant, i.jetonHash = null "
            + "where i.etat = :attente and i.expireA < :maintenant")
    int expirerAvant(@Param("attente") InvitationSociete.Etat attente, @Param("expire") InvitationSociete.Etat expire,
                     @Param("maintenant") Instant maintenant);

    /** Comme {@link #expirerAvant}, limite a une societe (appelee sous le verrou de cette societe). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query("update InvitationSociete i set i.etat = :expire, i.decideA = :maintenant, i.jetonHash = null "
            + "where i.societeId = :societeId and i.etat = :attente and i.expireA < :maintenant")
    int expirerAvantPourSociete(@Param("societeId") Long societeId, @Param("attente") InvitationSociete.Etat attente,
                                @Param("expire") InvitationSociete.Etat expire, @Param("maintenant") Instant maintenant);

    /**
     * Remplace le jeton d'une invitation (le champ inviteur devient le dernier expediteur) encore en attente et valable (ecriture conditionnelle) : l'ancien lien ne vaut
     * plus.
     *
     * @return 1 si le jeton est remplace, 0 sinon
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query("update InvitationSociete i set i.jetonHash = :nouveau, i.dernierEnvoiA = :maintenant, i.expireA = :expireA, "
            + "i.inviteParUserId = :acteur "
            + "where i.id = :id and i.jetonHash = :ancien and i.etat = :attendu and i.expireA > :maintenant")
    int renouveler(@Param("id") Long id, @Param("ancien") String ancien, @Param("nouveau") String nouveau,
                   @Param("attendu") InvitationSociete.Etat attendu, @Param("maintenant") Instant maintenant,
                   @Param("expireA") Instant expireA, @Param("acteur") Long acteur);

    /** Invitations d'une personne creees ou (re)envoyees apres {@code limite} (plafond horaire, compte en base). */
    @Query("select count(i) from InvitationSociete i where i.inviteParUserId = :userId "
            + "and (i.creeA > :limite or i.dernierEnvoiA > :limite)")
    long compterEnvoisRecents(@Param("userId") Long userId, @Param("limite") Instant limite);
}
