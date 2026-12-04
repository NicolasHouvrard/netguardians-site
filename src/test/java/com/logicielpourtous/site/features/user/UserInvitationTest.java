package com.logicielpourtous.site.features.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** Marque « invitation en attente » d'un compte cree a la demande du Maitre. */
class UserInvitationTest {

    private static User enAttente() {
        User u = new User();
        u.setSsoSeulement(true);
        u.creeEnAttenteInvitation();
        return u;
    }

    @Test
    void un_compte_cree_en_attente_est_inactif_non_verifie_et_marque() {
        User u = enAttente();

        assertThat(u.isActive()).isFalse();
        assertThat(u.isInvitationEnAttente()).isTrue();
        assertThat(u.getEmailVerifiedAt()).isNull();
    }

    @Test
    void desactiver_ou_activer_un_compte_en_attente_efface_l_invitation() {
        User desactive = enAttente();
        desactive.setActive(false);
        assertThat(desactive.isInvitationEnAttente()).isFalse();

        User active = enAttente();
        active.setActive(true);
        assertThat(active.isInvitationEnAttente()).isFalse();
    }

    @Test
    void activer_l_invitation_ouvre_le_compte_et_verifie_l_adresse() {
        User u = enAttente();

        u.activerInvitation();

        assertThat(u.isActive()).isTrue();
        assertThat(u.isInvitationEnAttente()).isFalse();
        assertThat(u.getEmailVerifiedAt()).isNotNull();
    }

    @Test
    void activer_l_invitation_est_refuse_hors_d_un_compte_en_attente_de_connexion_unique() {
        User sansMarque = new User();
        sansMarque.setSsoSeulement(true);
        sansMarque.setActive(false);
        assertThatThrownBy(sansMarque::activerInvitation).isInstanceOf(IllegalStateException.class);

        User motDePasse = new User();
        motDePasse.creeEnAttenteInvitation();
        assertThatThrownBy(motDePasse::activerInvitation).isInstanceOf(IllegalStateException.class);
        assertThat(motDePasse.isActive()).isFalse();
    }
}
