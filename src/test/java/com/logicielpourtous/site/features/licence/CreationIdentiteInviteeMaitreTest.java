package com.logicielpourtous.site.features.licence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.commun.AnnuaireIdentites;
import com.logicielpourtous.site.features.commun.AnnuaireIdentites.IdentiteAnnuaire;
import com.logicielpourtous.site.features.commun.AnnuaireIndisponibleException;
import com.logicielpourtous.site.features.commun.CreationIdentiteInvitee;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.role.RoleRepository;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;

/** Identite d'un invite sur le Maitre : meme chaine que la creation d'un serveur enrole, sans aucun rattachement. */
@SpringBootTest
@Transactional
class CreationIdentiteInviteeMaitreTest {

    @Autowired private CreationIdentiteInvitee creation;
    @Autowired private IdentiteCompteRepository identites;
    @Autowired private RattachementCompteRepository rattachements;
    @Autowired private UserRepository users;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private RoleRepository roles;
    @MockitoBean private AnnuaireIdentites annuaire;

    @BeforeEach
    void annuaireDisponible() {
        // Un mock renvoie faux pour la methode par defaut disponible() : on simule un annuaire configure.
        when(annuaire.disponible()).thenReturn(true);
    }

    private String adresse() {
        return "invite-" + UUID.randomUUID() + "@exemple.test";
    }

    @Test
    void uneAdresseInconnueCreeLIdentiteLeCompteLocalEtEnvoieLInvitationDeLAnnuaire() throws Exception {
        String mail = adresse();
        when(annuaire.chercher(mail)).thenReturn(Optional.empty());
        when(annuaire.creer(mail, "Alice")).thenReturn(new IdentiteAnnuaire("uid-" + mail, mail, true));
        when(annuaire.envoyerInvitation(mail)).thenReturn(true);
        long rattachementsAvant = rattachements.count();

        assertThat(creation.assurer(mail.toUpperCase(), "Alice")).isTrue();

        assertThat(identites.findByEmail(mail)).isPresent();
        assertThat(users.findAllByEmailIgnoreCase(mail)).hasSize(1);
        assertThat(rattachements.count()).isEqualTo(rattachementsAvant);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM identite_creation_en_cours WHERE email = ?", Long.class, mail))
                .isZero();
        verify(annuaire).envoyerInvitation(mail);
    }

    @Test
    void uneIdentiteDejaConnueNeRappelleNiLAnnuaireNiLInvitation() throws Exception {
        String mail = adresse();
        when(annuaire.chercher(mail)).thenReturn(Optional.empty());
        when(annuaire.creer(mail, "Alice")).thenReturn(new IdentiteAnnuaire("uid-" + mail, mail, true));
        when(annuaire.envoyerInvitation(mail)).thenReturn(true);
        assertThat(creation.assurer(mail, "Alice")).isTrue();
        org.mockito.Mockito.clearInvocations(annuaire);

        assertThat(creation.assurer(mail, "Alice")).isTrue();

        verify(annuaire, never()).creer(anyString(), org.mockito.ArgumentMatchers.any());
        verify(annuaire, never()).envoyerInvitation(anyString());
    }

    @Test
    void uneIdentiteDejaDansLAnnuaireEstEnregistreeSansNouvelleInvitation() throws Exception {
        String mail = adresse();
        when(annuaire.chercher(mail)).thenReturn(Optional.of(new IdentiteAnnuaire("uid-x", mail, true)));

        assertThat(creation.assurer(mail, "Alice")).isTrue();

        assertThat(identites.findByEmail(mail)).isPresent();
        verify(annuaire, never()).creer(anyString(), org.mockito.ArgumentMatchers.any());
        verify(annuaire, never()).envoyerInvitation(anyString());
    }

    @Test
    void uneIdentiteInactiveDeLAnnuaireEstRefusee() throws Exception {
        String mail = adresse();
        when(annuaire.chercher(mail)).thenReturn(Optional.of(new IdentiteAnnuaire("uid-x", mail, false)));
        assertThat(creation.assurer(mail, "Alice")).isFalse();
        assertThat(identites.findByEmail(mail)).isEmpty();
    }

    @Test
    void unCompteLocalReserveEstRefuseSansToucherLAnnuaire() throws Exception {
        String mail = adresse();
        User u = new User();
        u.setEmail(mail);
        u.setPassword("x");
        u.setFullName("Local");
        u.setActive(true);
        users.saveAndFlush(u);

        assertThat(creation.assurer(mail, "Alice")).isFalse();

        verify(annuaire, never()).creer(anyString(), org.mockito.ArgumentMatchers.any());
        assertThat(identites.findByEmail(mail)).isEmpty();
    }

    @Test
    void unAnnuaireIndisponibleDonneUnRefusSilencieux() throws Exception {
        String mail = adresse();
        when(annuaire.chercher(mail)).thenThrow(new AnnuaireIndisponibleException("hors service"));
        assertThat(creation.assurer(mail, "Alice")).isFalse();
        assertThat(identites.findByEmail(mail)).isEmpty();
    }

    @Test
    void unAnnuaireNonConfigureDonneFalseSansAucuneEcritureNiAppel() throws Exception {
        when(annuaire.disponible()).thenReturn(false);
        String mail = adresse();
        long identitesAvant = identites.count();
        long usersAvant = users.count();
        long rattachementsAvant = rattachements.count();
        long enCoursAvant = jdbc.queryForObject("SELECT count(*) FROM identite_creation_en_cours", Long.class);

        assertThat(creation.assurer(mail, "Alice")).isFalse();

        assertThat(identites.count()).isEqualTo(identitesAvant);
        assertThat(users.count()).isEqualTo(usersAvant);
        assertThat(rattachements.count()).isEqualTo(rattachementsAvant);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM identite_creation_en_cours", Long.class))
                .isEqualTo(enCoursAvant);
        verify(annuaire, never()).chercher(anyString());
        verify(annuaire, never()).creer(anyString(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void uneAdresseInvalideEstRefusee() {
        assertThat(creation.assurer("pas une adresse", "Alice")).isFalse();
    }

    @Test
    void eligibleRefuseUnCompteInactifEtUnAdministrateurMaisPasUnCompteOrdinaire() {
        String ordinaire = adresse();
        User u = new User();
        u.setEmail(ordinaire);
        u.setPassword("x");
        u.setFullName("Ordinaire");
        u.setActive(true);
        users.saveAndFlush(u);
        assertThat(creation.eligible(ordinaire)).isTrue();
        assertThat(creation.eligible(adresse())).isTrue();

        u.setActive(false);
        users.saveAndFlush(u);
        assertThat(creation.eligible(ordinaire)).isFalse();

        String admin = adresse();
        User a = new User();
        a.setEmail(admin);
        a.setPassword("x");
        a.setFullName("Admin");
        a.setActive(true);
        a.getRoles().add(roles.findByName("ROLE_ADMIN").orElseGet(() -> roles.save(new Role("ROLE_ADMIN"))));
        users.saveAndFlush(a);
        assertThat(creation.eligible(admin)).isFalse();
        assertThat(creation.eligible("pas une adresse")).isFalse();
    }

    @Test
    void eligibleRefuseUneIdentiteBloquee() {
        String mail = adresse();
        IdentiteCompte i = new IdentiteCompte();
        i.setEmail(mail);
        i.setLldapUid("uid-b");
        i.setEtat(IdentiteCompte.Etat.BLOQUEE);
        identites.saveAndFlush(i);
        assertThat(creation.eligible(mail)).isFalse();
    }
}
