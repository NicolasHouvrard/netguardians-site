package com.logicielpourtous.site.features.clients;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.support.TenantsDeTest;

/** Table des invitations de membres : index uniques, decision conditionnelle, expiration. Base neuve, aucun tenant suppose. */
@SpringBootTest
@Transactional
class InvitationSocieteRepositoryTest {

    @Autowired private InvitationSocieteRepository invitations;
    @Autowired private TenantRepository tenants;
    @Autowired private JdbcTemplate jdbc;

    private long tenantId;
    private long societeId;

    @BeforeEach
    void preparer() {
        tenantId = TenantsDeTest.nouveau(tenants).getId();
        societeId = societe();
    }

    private long societe() {
        String k = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        return jdbc.queryForObject("INSERT INTO societes_identites (tva, type) VALUES (?, 'CLIENT') RETURNING id",
                Long.class, "FR" + k);
    }

    private InvitationSociete invitation(long societe, String email, InvitationSociete.Etat etat) {
        InvitationSociete i = new InvitationSociete();
        i.setSocieteId(societe);
        i.setTenantId(tenantId);
        i.setEmail(email);
        i.setNom("Invite");
        i.setRole("ROLE_CLIENT");
        i.setEtat(etat);
        i.setJetonHash(etat == InvitationSociete.Etat.EN_ATTENTE ? "h-" + UUID.randomUUID() : null);
        i.setExpireA(Instant.now().plus(7, ChronoUnit.DAYS));
        return i;
    }

    @Test
    void la_migration_cree_la_table_et_les_index() {
        Integer table = jdbc.queryForObject(
                "SELECT count(*) FROM information_schema.tables WHERE table_name = 'invitation_societe'", Integer.class);
        assertThat(table).isEqualTo(1);
        List<String> index = jdbc.queryForList(
                "SELECT indexname FROM pg_indexes WHERE tablename = 'invitation_societe'", String.class);
        assertThat(index).contains("ux_invitation_jeton_hash", "ux_invitation_societe_email_attente",
                "ix_invitation_etat_expire");
    }

    @Test
    void deux_invitations_en_attente_meme_societe_meme_adresse_casse_differente_sont_refusees() {
        invitations.saveAndFlush(invitation(societeId, "marie@exemple.fr", InvitationSociete.Etat.EN_ATTENTE));

        assertThatThrownBy(() -> invitations.saveAndFlush(
                invitation(societeId, "MARIE@Exemple.fr", InvitationSociete.Etat.EN_ATTENTE)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void une_acceptee_et_une_en_attente_pour_la_meme_adresse_sont_acceptees() {
        invitations.saveAndFlush(invitation(societeId, "marie@exemple.fr", InvitationSociete.Etat.ACCEPTEE));
        invitations.saveAndFlush(invitation(societeId, "marie@exemple.fr", InvitationSociete.Etat.EN_ATTENTE));

        assertThat(invitations.countBySocieteIdAndEtat(societeId, InvitationSociete.Etat.EN_ATTENTE)).isEqualTo(1);
        assertThat(invitations.findBySocieteIdAndEmailAndEtat(societeId, "marie@exemple.fr",
                InvitationSociete.Etat.EN_ATTENTE)).isPresent();
    }

    @Test
    void la_meme_adresse_dans_une_autre_societe_est_acceptee() {
        invitations.saveAndFlush(invitation(societeId, "marie@exemple.fr", InvitationSociete.Etat.EN_ATTENTE));
        invitations.saveAndFlush(invitation(societe(), "marie@exemple.fr", InvitationSociete.Etat.EN_ATTENTE));
    }

    @Test
    void deux_invitations_ne_partagent_jamais_la_meme_empreinte() {
        InvitationSociete a = invitation(societeId, "a@exemple.fr", InvitationSociete.Etat.EN_ATTENTE);
        a.setJetonHash("meme-empreinte");
        invitations.saveAndFlush(a);
        InvitationSociete b = invitation(societeId, "b@exemple.fr", InvitationSociete.Etat.EN_ATTENTE);
        b.setJetonHash("meme-empreinte");

        assertThatThrownBy(() -> invitations.saveAndFlush(b)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void un_role_hors_liste_est_refuse() {
        InvitationSociete i = invitation(societeId, "a@exemple.fr", InvitationSociete.Etat.EN_ATTENTE);
        i.setRole("ROLE_ADMIN");

        assertThatThrownBy(() -> invitations.saveAndFlush(i)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void decider_renvoie_1_la_premiere_fois_puis_0() {
        InvitationSociete i = invitations.saveAndFlush(
                invitation(societeId, "a@exemple.fr", InvitationSociete.Etat.EN_ATTENTE));
        String hash = i.getJetonHash();
        Instant maintenant = Instant.now();

        assertThat(invitations.decider(i.getId(), hash, InvitationSociete.Etat.EN_ATTENTE,
                InvitationSociete.Etat.ACCEPTEE, maintenant)).isEqualTo(1);
        assertThat(invitations.decider(i.getId(), hash, InvitationSociete.Etat.EN_ATTENTE,
                InvitationSociete.Etat.ACCEPTEE, maintenant)).isZero();

        InvitationSociete relue = invitations.findById(i.getId()).orElseThrow();
        assertThat(relue.getEtat()).isEqualTo(InvitationSociete.Etat.ACCEPTEE);
        assertThat(relue.getJetonHash()).isNull();
        assertThat(relue.getDecideA()).isNotNull();
        assertThat(invitations.findByJetonHash(hash)).isEmpty();
    }

    @Test
    void decider_renvoie_0_si_l_invitation_est_expiree_ou_le_jeton_different() {
        InvitationSociete i = invitation(societeId, "a@exemple.fr", InvitationSociete.Etat.EN_ATTENTE);
        i.setExpireA(Instant.now().minus(1, ChronoUnit.HOURS));
        i = invitations.saveAndFlush(i);

        assertThat(invitations.decider(i.getId(), i.getJetonHash(), InvitationSociete.Etat.EN_ATTENTE,
                InvitationSociete.Etat.ACCEPTEE, Instant.now())).isZero();

        InvitationSociete valide = invitations.saveAndFlush(
                invitation(societeId, "b@exemple.fr", InvitationSociete.Etat.EN_ATTENTE));
        assertThat(invitations.decider(valide.getId(), "autre-empreinte", InvitationSociete.Etat.EN_ATTENTE,
                InvitationSociete.Etat.REFUSEE, Instant.now())).isZero();
    }

    @Test
    void expirer_avant_passe_les_invitations_depassees_a_expiree_sans_jeton() {
        InvitationSociete perimee = invitation(societeId, "a@exemple.fr", InvitationSociete.Etat.EN_ATTENTE);
        perimee.setExpireA(Instant.now().minus(1, ChronoUnit.HOURS));
        perimee = invitations.saveAndFlush(perimee);
        InvitationSociete valide = invitations.saveAndFlush(
                invitation(societeId, "b@exemple.fr", InvitationSociete.Etat.EN_ATTENTE));

        int n = invitations.expirerAvant(InvitationSociete.Etat.EN_ATTENTE, InvitationSociete.Etat.EXPIREE, Instant.now());

        assertThat(n).isGreaterThanOrEqualTo(1);
        InvitationSociete p = invitations.findById(perimee.getId()).orElseThrow();
        assertThat(p.getEtat()).isEqualTo(InvitationSociete.Etat.EXPIREE);
        assertThat(p.getJetonHash()).isNull();
        assertThat(p.getDecideA()).isNotNull();
        assertThat(invitations.findById(valide.getId()).orElseThrow().getEtat())
                .isEqualTo(InvitationSociete.Etat.EN_ATTENTE);
        assertThat(invitations.expirerAvant(InvitationSociete.Etat.EN_ATTENTE, InvitationSociete.Etat.EXPIREE,
                Instant.now().minus(30, ChronoUnit.DAYS))).isZero();
    }

    @Test
    void les_comptages_et_la_liste_par_societe() {
        invitations.saveAndFlush(invitation(societeId, "a@exemple.fr", InvitationSociete.Etat.EN_ATTENTE));
        invitations.saveAndFlush(invitation(societeId, "b@exemple.fr", InvitationSociete.Etat.EN_ATTENTE));
        invitations.saveAndFlush(invitation(societeId, "c@exemple.fr", InvitationSociete.Etat.ACCEPTEE));

        assertThat(invitations.countBySocieteIdAndEtat(societeId, InvitationSociete.Etat.EN_ATTENTE)).isEqualTo(2);
        assertThat(invitations.findBySocieteIdAndTenantIdAndEtatOrderByCreeADesc(societeId, tenantId,
                InvitationSociete.Etat.EN_ATTENTE)).hasSize(2);
        assertThat(invitations.findBySocieteIdAndTenantIdAndEtatOrderByCreeADesc(societeId, tenantId + 999,
                InvitationSociete.Etat.EN_ATTENTE)).isEmpty();
    }

    @Test
    void le_gabarit_invitation_est_accepte_par_la_contrainte_de_la_table_des_gabarits() {
        jdbc.update("DELETE FROM mail_templates WHERE type = 'INVITATION_SOCIETE'");
        jdbc.update("INSERT INTO mail_templates (type, subject, html_body) VALUES ('INVITATION_SOCIETE', 's', 'b')");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM mail_templates WHERE type = 'INVITATION_SOCIETE'",
                Integer.class)).isEqualTo(1);
    }
}
