package com.logicielpourtous.site.support;

import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.user.Appartenance;
import com.logicielpourtous.site.features.user.User;

/**
 * Jeu de donnees pour les tests web du personnel (ROLE_USER) : la regle d'appartenance des fiches ne laisse le personnel
 * qu'aux fiches de SON partenaire. Donne un proprietaire a une fiche (societe partenaire, societe cliente liee et
 * enregistree pour la fiche) et fabrique le personnel de ce partenaire. A appeler dans la transaction du test.
 */
public final class ProprietaireFicheDeTest {

    private static final AtomicLong COMPTEUR = new AtomicLong();

    private ProprietaireFicheDeTest() {
    }

    /** Societe partenaire a laquelle la fiche appartient desormais (ligne de registre + lien + capacites). */
    public static Long donnerUnPartenaire(JdbcTemplate jdbc, Long ficheId) {
        Long partenaire = societe(jdbc, "PARTENAIRE");
        rattacher(jdbc, ficheId, partenaire);
        return partenaire;
    }

    /** Rattache la fiche a ce partenaire deja existant (ligne de registre cliente + lien). */
    public static void rattacher(JdbcTemplate jdbc, Long ficheId, Long partenaire) {
        Long client = societe(jdbc, "CLIENT");
        jdbc.update("UPDATE societes_identites SET fiche_type = 'customers', fiche_id = ? WHERE id = ?", ficheId,
                client);
        jdbc.update("INSERT INTO liens_clients (client_societe_id, partenaire_societe_id, origine) VALUES (?, ?, 'PARTENAIRE')",
                client, partenaire);
    }

    /** Membre du personnel (role donne) de la societe partenaire, tel que la session le presente. */
    public static CustomUserDetails personnelDuPartenaire(Tenant tenant, Long partenaireSocieteId, String... roles) {
        User p = new User();
        // Un acces du partenaire est trace sous l'identifiant de son auteur : un compte sans identifiant n'en a pas.
        ReflectionTestUtils.setField(p, "id", 960_000_000L + COMPTEUR.incrementAndGet());
        p.setEmail("appelant-" + COMPTEUR.incrementAndGet() + "-" + System.nanoTime() + "@exemple.org");
        p.setPassword("x");
        p.setFullName("Appelant");
        p.setActive(true);
        p.setTenant(tenant);
        java.util.Set<Role> ensemble = new java.util.HashSet<>();
        for (String role : roles) {
            ensemble.add(new Role(role, role, "ESN"));
        }
        p.setRoles(ensemble);
        Appartenance a = new Appartenance();
        a.setTenant(tenant);
        a.setSocieteId(partenaireSocieteId);
        return ComptesDeTest.persister(new CustomUserDetails(p, List.of(a), null));
    }

    private static Long societe(JdbcTemplate jdbc, String capacite) {
        String siren = String.format("8%08d", (System.nanoTime() / 1000 + COMPTEUR.incrementAndGet()) % 100_000_000L);
        Long id = jdbc.queryForObject(
                "INSERT INTO societes_identites (siren, tva, type) VALUES (?, ?, 'CLIENT') RETURNING id", Long.class,
                siren, "FR" + siren);
        jdbc.update("INSERT INTO societe_capacites (societe_id, capacite) VALUES (?, ?)", id, capacite);
        return id;
    }
}
