package com.logicielpourtous.site.features.customers;

import com.logicielpourtous.site.support.ComptesDeTest;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.role.RoleRepository;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;
import com.logicielpourtous.site.sdk.IdentiteContrat;
import com.logicielpourtous.site.sdk.IdentiteContrat.IdentiteCourante;
import com.logicielpourtous.site.support.TenantsDeTest;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

/**
 * Les ecrans de fiches clients appliquent la regle d'appartenance : liste et recherche filtrees en base, refus 404
 * indiscernable d'une fiche inconnue, routes de comptes reservees a l'ADMIN. Vraie chaine web, identite simulee.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class CustomerControllerIsolationTest {

    private static final AtomicLong COMPTEUR = new AtomicLong();

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private ContactRepository contactRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private RoleRepository roleRepository;
    @PersistenceContext private EntityManager entityManager;

    @MockitoBean private IdentiteContrat identite;

    private Long partenaire;
    private Long autrePartenaire;
    private Long ficheMienne;
    private Long ficheAutre;
    private Long ficheOrpheline;
    private String marque;

    @BeforeEach
    void preparer() {
        TenantsDeTest.premier(tenantRepository);
        marque = "zq" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        partenaire = societe(true, false);
        autrePartenaire = societe(true, false);
        Long client = societe(false, true);
        Long clientAutre = societe(false, true);
        lier(client, partenaire);
        lier(clientAutre, autrePartenaire);
        ficheMienne = fiche("Mienne " + marque, "mienne-" + marque + "@exemple.org");
        ficheAutre = fiche("Autrui " + marque, "autrui-" + marque + "@exemple.org");
        ficheOrpheline = fiche("Orpheline " + marque, "orpheline-" + marque + "@exemple.org");
        registrer(client, ficheMienne);
        registrer(clientAutre, ficheAutre);
        agir(partenaire, "ROLE_USER");
    }

    // ---------- liste et recherche ----------

    @Test
    void listeNeMontreQueLesFichesVisibles() throws Exception {
        List<Long> ids = idsDeLaListe(get("/intra/customers"));

        assertThat(ids).contains(ficheMienne).doesNotContain(ficheAutre, ficheOrpheline);
    }

    @Test
    void rechercheNeFaitPasApparaitreUneFicheHorsPerimetre() throws Exception {
        // Fragments du nom et de l'e-mail de la fiche d'un autre partenaire : rien ne ressort.
        assertThat(idsDeLaListe(get("/intra/customers").param("q", "Autrui " + marque))).isEmpty();
        assertThat(idsDeLaListe(get("/intra/customers").param("q", "autrui-" + marque))).isEmpty();
        assertThat(idsDeLaListe(get("/intra/customers").param("q", "orpheline-" + marque))).isEmpty();
        // La meme recherche sur le marqueur commun ne ramene que la fiche du partenaire.
        assertThat(idsDeLaListe(get("/intra/customers").param("q", marque))).containsExactly(ficheMienne);
    }

    @Test
    void adminSansSocieteActiveNeVoitQueLesFichesSansProprietaire() throws Exception {
        agir(null, "ROLE_ADMIN");

        assertThat(idsDeLaListe(get("/intra/customers").param("q", marque))).containsExactly(ficheOrpheline);
    }

    @Test
    void listeSupporteUnTresGrandNombreDeFichesVisibles() {
        // Au-dela de la limite de 32 767 parametres de PostgreSQL : un seul parametre tableau, pas une liste IN.
        List<Long> ids = new ArrayList<>();
        for (long i = 1; i <= 40_000; i++) {
            ids.add(-i);
        }
        ids.add(ficheMienne);

        assertThat(customerRepository.rechercherParmi(ids.toArray(Long[]::new), "")).extracting(Customer::getId)
                .containsExactly(ficheMienne);
        assertThat(customerRepository.rechercherParmi(ids.toArray(Long[]::new), marque)).extracting(Customer::getId)
                .containsExactly(ficheMienne);
    }

    // ---------- detail et modification ----------

    @Test
    void gestionnaireDuPartenaireAccedeAuxEcransDeSesFichesSeulement() throws Exception {
        agir(partenaire, "ROLE_GESTIONNAIRE");

        MvcResult liste = mockMvc.perform(get("/intra/customers").with(user(personnel("ROLE_GESTIONNAIRE"))))
                .andReturn();
        MvcResult sienne = mockMvc.perform(get("/intra/customers/{id}", ficheMienne)
                .with(user(personnel("ROLE_GESTIONNAIRE")))).andReturn();
        MvcResult autre = mockMvc.perform(get("/intra/customers/{id}", ficheAutre)
                .with(user(personnel("ROLE_GESTIONNAIRE")))).andReturn();
        MvcResult comptes = mockMvc.perform(post("/intra/customers/{id}/team/add", ficheMienne)
                .param("fullName", "A B").param("email", "g-" + marque + "@exemple.org").param("password", "mot-de-passe")
                .with(user(personnel("ROLE_GESTIONNAIRE"))).with(csrf())).andReturn();

        assertThat(liste.getResponse().getStatus()).isEqualTo(200);
        assertThat(sienne.getResponse().getStatus()).isEqualTo(200);
        assertThat(autre.getResponse().getStatus()).isEqualTo(404);
        assertThat(comptes.getResponse().getStatus()).isEqualTo(404);
        assertThat(userRepository.findByEmail("g-" + marque + "@exemple.org")).isEmpty();
    }

    @Test
    void detailFicheDUnAutrePartenaire404() throws Exception {
        MvcResult inconnue = mockMvc.perform(get("/intra/customers/{id}", -1L).with(user(personnel("ROLE_USER"))))
                .andReturn();
        MvcResult autre = mockMvc.perform(get("/intra/customers/{id}", ficheAutre).with(user(personnel("ROLE_USER"))))
                .andReturn();

        assertThat(autre.getResponse().getStatus()).isEqualTo(404);
        assertIdentiques(inconnue, autre);
    }

    @Test
    void detailFicheSansProprietaire404PourLePartenaire() throws Exception {
        MvcResult res = mockMvc.perform(get("/intra/customers/{id}", ficheOrpheline).with(user(personnel("ROLE_USER"))))
                .andReturn();

        assertThat(res.getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    void detailDeSaFicheEst200() throws Exception {
        MvcResult res = mockMvc.perform(get("/intra/customers/{id}", ficheMienne).with(user(personnel("ROLE_USER"))))
                .andReturn();

        assertThat(res.getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void modificationFicheDUnAutrePartenaire404() throws Exception {
        MvcResult inconnue = mockMvc.perform(post("/intra/customers/{id}", -1L).param("companyName", "Pirate")
                .with(user(personnel("ROLE_USER"))).with(csrf())).andReturn();
        MvcResult autre = mockMvc.perform(post("/intra/customers/{id}", ficheAutre).param("companyName", "Pirate")
                .with(user(personnel("ROLE_USER"))).with(csrf())).andReturn();

        assertThat(autre.getResponse().getStatus()).isEqualTo(404);
        assertIdentiques(inconnue, autre);
        assertThat(jdbc.queryForObject("SELECT companyname FROM customers WHERE id = ?", String.class, ficheAutre))
                .isEqualTo("Autrui " + marque);
    }

    @Test
    void routesSousUneFicheDUnAutrePartenaire404() throws Exception {
        // L'identite vue par la regle est la meme que l'utilisateur Spring : ADMIN. Seul le controle de fiche refuse.
        agir(partenaire, "ROLE_ADMIN");
        Compte c = compte(ficheAutre);
        Compte sansAcces = contactSansCompte(ficheAutre);
        Long site = siteDe(ficheAutre);
        String base = "/intra/customers/" + ficheAutre;
        List<String> chemins = List.of(base + "/contacts", base + "/sites", base + "/team/add",
                base + "/contacts/" + sansAcces.contactId() + "/create-access",
                base + "/contacts/" + c.contactId() + "/revoke-access",
                base + "/contacts/" + c.contactId() + "/reset-password",
                base + "/contacts/" + c.contactId() + "/promote", base + "/contacts/" + c.contactId() + "/demote",
                base + "/contacts/" + c.contactId() + "/delete",
                base + "/team/" + c.userId() + "/promote", base + "/team/" + c.userId() + "/demote",
                base + "/team/" + c.userId() + "/edit", base + "/team/" + c.userId() + "/delete",
                base + "/sites/" + site + "/delete");
        for (String chemin : chemins) {
            MvcResult res = mockMvc.perform(post(chemin)
                    .param("firstName", "A").param("lastName", "B").param("name", "S").param("fullName", "A B")
                    .param("email", "x-" + marque + "@exemple.org").param("password", "mot-de-passe-pose")
                    .with(user(personnel("ROLE_ADMIN"))).with(csrf())).andReturn();
            assertThat(res.getResponse().getStatus()).as(chemin).isEqualTo(404);
        }
        entityManager.flush();
        entityManager.clear();
        assertThat(userRepository.findById(c.userId()).orElseThrow().getPassword()).isEqualTo(c.empreinte());
        assertThat(contactRepository.findById(c.contactId()).orElseThrow().getUserId()).isEqualTo(c.userId());
        assertThat(contactRepository.findById(sansAcces.contactId()).orElseThrow().getUserId()).isNull();
        assertThat(userRepository.findByEmail("x-" + marque + "@exemple.org")).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM contacts WHERE customer_id = ?", Integer.class,
                ficheAutre)).isEqualTo(2);
    }

    @Test
    void identifiantsDUneAutreFicheDansUneFicheAutorisee404() throws Exception {
        agir(partenaire, "ROLE_ADMIN");
        Compte c = compte(ficheAutre);
        Compte sansAcces = contactSansCompte(ficheAutre);
        Long site = siteDe(ficheAutre);
        String base = "/intra/customers/" + ficheMienne;
        List<String> chemins = List.of(
                base + "/contacts/" + sansAcces.contactId() + "/create-access",
                base + "/contacts/" + c.contactId() + "/revoke-access",
                base + "/contacts/" + c.contactId() + "/reset-password",
                base + "/contacts/" + c.contactId() + "/promote", base + "/contacts/" + c.contactId() + "/demote",
                base + "/contacts/" + c.contactId() + "/delete",
                base + "/team/" + c.userId() + "/promote", base + "/team/" + c.userId() + "/demote",
                base + "/team/" + c.userId() + "/edit", base + "/team/" + c.userId() + "/delete",
                base + "/sites/" + site + "/delete");
        for (String chemin : chemins) {
            MvcResult res = mockMvc.perform(post(chemin)
                    .param("fullName", "Nom Pris").param("email", "y-" + marque + "@exemple.org")
                    .param("password", "mot-de-passe-pose").param("role", "CLIENT")
                    .with(user(personnel("ROLE_ADMIN"))).with(csrf())).andReturn();
            assertThat(res.getResponse().getStatus()).as(chemin).isEqualTo(404);
        }
        entityManager.flush();
        entityManager.clear();
        assertThat(userRepository.findById(c.userId()).orElseThrow().getPassword()).isEqualTo(c.empreinte());
        assertThat(contactRepository.findById(c.contactId())).isPresent();
        assertThat(contactRepository.findById(sansAcces.contactId()).orElseThrow().getUserId()).isNull();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sites WHERE id = ?", Integer.class, site)).isEqualTo(1);
    }

    // ---------- PublicCustomerController (/delete, /save, /add) ----------

    @Test
    void suppressionDeFicheDUnAutrePartenaire404() throws Exception {
        // ADMIN : le refus vient du controle de fiche, pas du role.
        agir(partenaire, "ROLE_ADMIN");
        MvcResult inconnue = mockMvc.perform(post("/intra/customers/delete/{id}", -1L)
                .with(user(personnel("ROLE_ADMIN"))).with(csrf())).andReturn();
        MvcResult autre = mockMvc.perform(post("/intra/customers/delete/{id}", ficheAutre)
                .with(user(personnel("ROLE_ADMIN"))).with(csrf())).andReturn();

        assertThat(autre.getResponse().getStatus()).isEqualTo(404);
        assertIdentiques(inconnue, autre);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM customers WHERE id = ?", Integer.class, ficheAutre))
                .isEqualTo(1);
    }

    @Test
    void suppressionDeSaFicheAutoriseeALAdminSeulement() throws Exception {
        for (String role : new String[] {"ROLE_USER", "ROLE_GESTIONNAIRE"}) {
            agir(partenaire, role);
            MvcResult refus = mockMvc.perform(post("/intra/customers/delete/{id}", ficheMienne)
                    .with(user(personnel(role))).with(csrf())).andReturn();
            assertThat(refus.getResponse().getStatus()).as(role).isEqualTo(404);
        }
        entityManager.flush();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM customers WHERE id = ?", Integer.class, ficheMienne))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM societes_identites WHERE fiche_id = ?", Integer.class,
                ficheMienne)).isEqualTo(1);

        agir(partenaire, "ROLE_ADMIN");
        MvcResult res = mockMvc.perform(post("/intra/customers/delete/{id}", ficheMienne)
                .with(user(personnel("ROLE_ADMIN"))).with(csrf())).andReturn();

        assertThat(res.getResponse().getStatus()).isEqualTo(302);
        entityManager.flush();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM customers WHERE id = ?", Integer.class, ficheMienne))
                .isZero();
    }

    @Test
    void suppressionDeFicheRetireLaLigneDeRegistreSonLienEtSesCapacites() throws Exception {
        Long societe = jdbc.queryForObject("SELECT id FROM societes_identites WHERE fiche_type = 'customers' "
                + "AND fiche_id = ?", Long.class, ficheMienne);
        agir(partenaire, "ROLE_ADMIN");

        MvcResult res = mockMvc.perform(post("/intra/customers/delete/{id}", ficheMienne)
                .with(user(personnel("ROLE_ADMIN"))).with(csrf())).andReturn();

        assertThat(res.getResponse().getStatus()).isEqualTo(302);
        entityManager.flush();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM societes_identites WHERE id = ?", Integer.class,
                societe)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM liens_clients WHERE client_societe_id = ?",
                Integer.class, societe)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM societe_capacites WHERE societe_id = ?",
                Integer.class, societe)).isZero();
    }

    @Test
    void suppressionDeLaFicheDUnPartenaireRefusee404() throws Exception {
        Long societe = jdbc.queryForObject("SELECT id FROM societes_identites WHERE fiche_type = 'customers' "
                + "AND fiche_id = ?", Long.class, ficheMienne);
        jdbc.update("INSERT INTO societe_capacites (societe_id, capacite) VALUES (?, 'PARTENAIRE')", societe);
        Compte c = compte(ficheMienne);
        agir(partenaire, "ROLE_ADMIN");

        MvcResult res = mockMvc.perform(post("/intra/customers/delete/{id}", ficheMienne)
                .with(user(personnel("ROLE_ADMIN"))).with(csrf())).andReturn();

        assertThat(res.getResponse().getStatus()).isEqualTo(404);
        entityManager.flush();
        entityManager.clear();
        assertThat(customerRepository.findById(ficheMienne)).isPresent();
        assertThat(contactRepository.findById(c.contactId())).isPresent();
        assertThat(userRepository.findById(c.userId())).isPresent();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM societes_identites WHERE id = ? AND fiche_id = ?",
                Integer.class, societe, ficheMienne)).isEqualTo(1);
    }

    @Test
    void suppressionDeFicheGardeLaSocieteSiDAutresDonneesLaReferencent() throws Exception {
        Long societe = jdbc.queryForObject("SELECT id FROM societes_identites WHERE fiche_type = 'customers' "
                + "AND fiche_id = ?", Long.class, ficheMienne);
        jdbc.update("INSERT INTO plafonds_client (client_societe_id, droit) VALUES (?, 'clients.lire')", societe);
        agir(partenaire, "ROLE_ADMIN");

        MvcResult res = mockMvc.perform(post("/intra/customers/delete/{id}", ficheMienne)
                .with(user(personnel("ROLE_ADMIN"))).with(csrf())).andReturn();

        assertThat(res.getResponse().getStatus()).isEqualTo(302);
        entityManager.flush();
        // La societe reste (elle est referencee ailleurs) mais ne designe plus une fiche disparue.
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM societes_identites WHERE id = ? AND fiche_id IS NULL "
                + "AND fiche_type IS NULL", Integer.class, societe)).isEqualTo(1);
    }

    @Test
    void enregistrementDeFicheDUnAutrePartenaire404() throws Exception {
        MvcResult res = mockMvc.perform(post("/intra/customers/save").param("id", String.valueOf(ficheAutre))
                .param("companyName", "Pirate").with(user(personnel("ROLE_USER"))).with(csrf())).andReturn();

        assertThat(res.getResponse().getStatus()).isEqualTo(404);
        assertThat(jdbc.queryForObject("SELECT companyname FROM customers WHERE id = ?", String.class, ficheAutre))
                .isEqualTo("Autrui " + marque);
    }

    @Test
    void enregistrementDeSaFicheAutorise() throws Exception {
        MvcResult res = mockMvc.perform(post("/intra/customers/save").param("id", String.valueOf(ficheMienne))
                .param("companyName", "Renommee " + marque).with(user(personnel("ROLE_USER"))).with(csrf()))
                .andReturn();

        assertThat(res.getResponse().getStatus()).isEqualTo(302);
        entityManager.flush();
        assertThat(jdbc.queryForObject("SELECT companyname FROM customers WHERE id = ?", String.class, ficheMienne))
                .isEqualTo("Renommee " + marque);
    }

    @Test
    void creationParLeFormulairePublicReserveeAAdmin() throws Exception {
        String nom = "Formulaire " + marque;

        MvcResult refus = mockMvc.perform(post("/intra/customers/save").param("companyName", nom)
                .with(user(personnel("ROLE_USER"))).with(csrf())).andReturn();
        MvcResult formulaire = mockMvc.perform(get("/intra/customers/add").with(user(personnel("ROLE_USER"))))
                .andReturn();

        assertThat(refus.getResponse().getStatus()).isEqualTo(404);
        assertThat(formulaire.getResponse().getStatus()).isEqualTo(404);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM customers WHERE companyname = ?", Integer.class, nom))
                .isZero();

        // Admin d'un partenaire secondaire : meme 404.
        agir(partenaire, "ROLE_ADMIN");
        assertThat(mockMvc.perform(post("/intra/customers/save").param("companyName", nom)
                .with(user(personnel("ROLE_ADMIN"))).with(csrf())).andReturn().getResponse().getStatus())
                .isEqualTo(404);
        assertThat(mockMvc.perform(get("/intra/customers/add").with(user(personnel("ROLE_ADMIN"))))
                .andReturn().getResponse().getStatus()).isEqualTo(404);

        agir(null, "ROLE_ADMIN"); // admin du partenaire principal
        assertThat(mockMvc.perform(get("/intra/customers/add").with(user(personnel("ROLE_ADMIN"))))
                .andReturn().getResponse().getStatus()).isEqualTo(200);
        MvcResult ok = mockMvc.perform(post("/intra/customers/save").param("companyName", nom)
                .with(user(personnel("ROLE_ADMIN"))).with(csrf())).andReturn();
        assertThat(ok.getResponse().getStatus()).isEqualTo(302);
        entityManager.flush();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM customers WHERE companyname = ?", Integer.class, nom))
                .isEqualTo(1);
    }

    // ---------- bouton Nouveau ----------

    @Test
    void boutonNouveauVisibleDeLAdminSeulement() throws Exception {
        String lienNouveau = "/intra/customers/new";
        String pourUser = mockMvc.perform(get("/intra/customers").with(user(personnel("ROLE_USER"))))
                .andReturn().getResponse().getContentAsString();
        agir(partenaire, "ROLE_ADMIN"); // admin d'un partenaire secondaire
        String pourSecondaire = mockMvc.perform(get("/intra/customers").with(user(personnel("ROLE_ADMIN"))))
                .andReturn().getResponse().getContentAsString();
        agir(null, "ROLE_ADMIN"); // admin du partenaire principal
        String pourPrincipal = mockMvc.perform(get("/intra/customers").with(user(personnel("ROLE_ADMIN"))))
                .andReturn().getResponse().getContentAsString();

        assertThat(pourUser).doesNotContain(lienNouveau);
        assertThat(pourSecondaire).doesNotContain(lienNouveau);
        assertThat(pourPrincipal).contains(lienNouveau);
    }

    // ---------- comptes de connexion : ADMIN seulement ----------

    @Test
    void routesComptesRefuseesAuPartenaireNonAdmin() throws Exception {
        Compte c = compte(ficheMienne);
        Compte sansAcces = contactSansCompte(ficheMienne);
        String base = "/intra/customers/" + ficheMienne;
        List<String> chemins = List.of(
                base + "/contacts/" + sansAcces.contactId() + "/create-access",
                base + "/contacts/" + c.contactId() + "/revoke-access",
                base + "/contacts/" + c.contactId() + "/reset-password",
                base + "/contacts/" + c.contactId() + "/promote",
                base + "/contacts/" + c.contactId() + "/demote",
                base + "/contacts/" + c.contactId() + "/delete",
                base + "/team/add",
                base + "/team/" + c.userId() + "/promote",
                base + "/team/" + c.userId() + "/demote",
                base + "/team/" + c.userId() + "/edit",
                base + "/team/" + c.userId() + "/delete");
        for (String chemin : chemins) {
            MvcResult res = mockMvc.perform(post(chemin)
                    .param("fullName", "Nom Pris").param("email", "nouveau-" + marque + "@exemple.org")
                    .param("password", "mot-de-passe-pose").param("role", "CLIENT")
                    .with(user(personnel("ROLE_USER"))).with(csrf())).andReturn();
            assertThat(res.getResponse().getStatus()).as(chemin).isEqualTo(404);
        }
        entityManager.flush();
        entityManager.clear();
        // Aucun effet : le compte existe toujours, lie a son contact, mot de passe intact ; pas de nouveau compte.
        User apres = userRepository.findById(c.userId()).orElseThrow();
        assertThat(apres.getPassword()).isEqualTo(c.empreinte());
        assertThat(apres.getEmail()).isEqualTo(c.email());
        assertThat(contactRepository.findById(c.contactId()).orElseThrow().getUserId()).isEqualTo(c.userId());
        assertThat(contactRepository.findById(sansAcces.contactId()).orElseThrow().getUserId()).isNull();
        assertThat(userRepository.findByEmail("nouveau-" + marque + "@exemple.org")).isEmpty();
    }

    @Test
    void ajoutDeContactAvecMotDePasseRefuseAuNonAdminMaisSansCompteAutorise() throws Exception {
        MvcResult avecCompte = mockMvc.perform(post("/intra/customers/{id}/contacts", ficheMienne)
                .param("firstName", "A").param("lastName", "B").param("email", "c-" + marque + "@exemple.org")
                .param("password", "mot-de-passe-pose").with(user(personnel("ROLE_USER"))).with(csrf())).andReturn();
        MvcResult sansCompte = mockMvc.perform(post("/intra/customers/{id}/contacts", ficheMienne)
                .param("firstName", "A").param("lastName", "B").param("email", "d-" + marque + "@exemple.org")
                .with(user(personnel("ROLE_USER"))).with(csrf())).andReturn();

        assertThat(avecCompte.getResponse().getStatus()).isEqualTo(404);
        assertThat(userRepository.findByEmail("c-" + marque + "@exemple.org")).isEmpty();
        assertThat(sansCompte.getResponse().getStatus()).isEqualTo(302);
    }

    @Test
    void adminAccedeAuxComptesDeSesClients() throws Exception {
        agir(partenaire, "ROLE_ADMIN");
        Compte c = compte(ficheMienne);

        MvcResult res = mockMvc.perform(post("/intra/customers/{id}/contacts/{cid}/reset-password", ficheMienne,
                c.contactId()).param("password", "mot-de-passe-pose")
                .with(user(personnel("ROLE_ADMIN"))).with(csrf())).andReturn();

        assertThat(res.getResponse().getStatus()).isEqualTo(302);
        entityManager.flush();
        entityManager.clear();
        assertThat(userRepository.findById(c.userId()).orElseThrow().getPassword()).isNotEqualTo(c.empreinte());
    }

    @Test
    void adminDUnPartenaireNeGerePasUnCompteRattacheAUneAutreSociete() throws Exception {
        agir(partenaire, "ROLE_ADMIN");
        Compte c = compte(ficheMienne);
        jdbc.update("INSERT INTO appartenances (user_id, tenant_id, societe_id) VALUES (?, ?, ?)", c.userId(),
                TenantsDeTest.premier(tenantRepository).getId(), autrePartenaire);
        entityManager.clear();

        MvcResult reinit = mockMvc.perform(post("/intra/customers/{id}/contacts/{cid}/reset-password", ficheMienne,
                c.contactId()).param("password", "mot-de-passe-pose")
                .with(user(personnel("ROLE_ADMIN"))).with(csrf())).andReturn();
        MvcResult suppr = mockMvc.perform(post("/intra/customers/{id}/contacts/{cid}/delete", ficheMienne,
                c.contactId()).with(user(personnel("ROLE_ADMIN"))).with(csrf())).andReturn();

        assertThat(reinit.getResponse().getStatus()).isEqualTo(302);
        assertThat(suppr.getResponse().getStatus()).isEqualTo(302);
        entityManager.flush();
        entityManager.clear();
        assertThat(userRepository.findById(c.userId()).orElseThrow().getPassword()).isEqualTo(c.empreinte());
        assertThat(contactRepository.findById(c.contactId())).isPresent();
    }

    @Test
    void adminNeTouchePasLesComptesDUneFicheDUnAutrePartenaire() throws Exception {
        agir(partenaire, "ROLE_ADMIN");
        Compte c = compte(ficheAutre);

        MvcResult res = mockMvc.perform(post("/intra/customers/{id}/contacts/{cid}/reset-password", ficheAutre,
                c.contactId()).param("password", "mot-de-passe-pose")
                .with(user(personnel("ROLE_ADMIN"))).with(csrf())).andReturn();

        assertThat(res.getResponse().getStatus()).isEqualTo(404);
        entityManager.flush();
        entityManager.clear();
        assertThat(userRepository.findById(c.userId()).orElseThrow().getPassword()).isEqualTo(c.empreinte());
    }

    // ---------- creation (R1) ----------

    @Test
    void creationDeFicheParAdminProduitUneFicheSansProprietaire() throws Exception {
        // ADMIN du partenaire principal (societe active nulle, appartenance historique).
        agir(null, "ROLE_ADMIN");
        String nom = "Creee " + marque;

        MvcResult res = mockMvc.perform(post("/intra/customers").param("companyName", nom)
                .with(user(personnel("ROLE_ADMIN"))).with(csrf())).andReturn();

        assertThat(res.getResponse().getStatus()).isEqualTo(302);
        Long id = jdbc.queryForObject("SELECT id FROM customers WHERE companyname = ?", Long.class, nom);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM societes_identites WHERE fiche_type = 'customers' AND fiche_id = ?",
                Integer.class, id)).isZero();
        // Visible de l'ADMIN principal, invisible de l'ADMIN d'un autre partenaire et du partenaire non admin.
        assertThat(mockMvc.perform(get("/intra/customers/{id}", id).with(user(personnel("ROLE_ADMIN"))))
                .andReturn().getResponse().getStatus()).isEqualTo(200);
        agir(partenaire, "ROLE_ADMIN"); // admin d'un partenaire secondaire
        assertThat(mockMvc.perform(get("/intra/customers/{id}", id).with(user(personnel("ROLE_ADMIN"))))
                .andReturn().getResponse().getStatus()).isEqualTo(404);
        agir(partenaire, "ROLE_USER");
        assertThat(mockMvc.perform(get("/intra/customers/{id}", id).with(user(personnel("ROLE_USER"))))
                .andReturn().getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    void creationDeFicheRefuseeAuNonAdmin() throws Exception {
        // Une fiche creee ici serait sans proprietaire donc invisible de son auteur : reservee a l'ADMIN.
        String nom = "Interdite " + marque;

        MvcResult res = mockMvc.perform(post("/intra/customers").param("companyName", nom)
                .with(user(personnel("ROLE_USER"))).with(csrf())).andReturn();

        assertThat(res.getResponse().getStatus()).isEqualTo(404);
        agir(partenaire, "ROLE_ADMIN"); // admin d'un partenaire secondaire : meme refus
        assertThat(mockMvc.perform(post("/intra/customers").param("companyName", nom)
                .with(user(personnel("ROLE_ADMIN"))).with(csrf())).andReturn().getResponse().getStatus())
                .isEqualTo(404);
        assertThat(mockMvc.perform(get("/intra/customers/new").with(user(personnel("ROLE_ADMIN"))))
                .andReturn().getResponse().getStatus()).isEqualTo(404);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM customers WHERE companyname = ?", Integer.class, nom))
                .isZero();
    }

    // ---------- suppression avec comptes ; enregistrement sans effet sur les collections ----------

    @Test
    void suppressionDeFicheAvecCompteReserveeAAdmin() throws Exception {
        Compte c = compte(ficheMienne);

        MvcResult refus = mockMvc.perform(post("/intra/customers/delete/{id}", ficheMienne)
                .with(user(personnel("ROLE_USER"))).with(csrf())).andReturn();

        assertThat(refus.getResponse().getStatus()).isEqualTo(404);
        entityManager.flush();
        entityManager.clear();
        assertThat(customerRepository.findById(ficheMienne)).isPresent();
        assertThat(contactRepository.findById(c.contactId())).isPresent();
        assertThat(userRepository.findById(c.userId())).isPresent();

        agir(partenaire, "ROLE_ADMIN");
        MvcResult ok = mockMvc.perform(post("/intra/customers/delete/{id}", ficheMienne)
                .with(user(personnel("ROLE_ADMIN"))).with(csrf())).andReturn();
        assertThat(ok.getResponse().getStatus()).isEqualTo(302);
        entityManager.flush();
        entityManager.clear();
        assertThat(customerRepository.findById(ficheMienne)).isEmpty();
        assertThat(contactRepository.findById(c.contactId())).isEmpty();
        assertThat(userRepository.findById(c.userId())).isEmpty();
    }

    @Test
    void suppressionDeSiteAvecCompteReserveeAAdmin() throws Exception {
        Long site = siteDe(ficheMienne);
        Compte c = compte(ficheMienne);
        jdbc.update("UPDATE contacts SET site_id = ? WHERE id = ?", site, c.contactId());
        entityManager.clear();

        MvcResult refus = mockMvc.perform(post("/intra/customers/{id}/sites/{sid}/delete", ficheMienne, site)
                .with(user(personnel("ROLE_USER"))).with(csrf())).andReturn();
        MvcResult refusApi = mockMvc.perform(
                org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .delete("/intra/customers/{id}/sites/delete/{sid}", ficheMienne, site)
                        .with(user(personnel("ROLE_USER"))).with(csrf())).andReturn();

        assertThat(refus.getResponse().getStatus()).isEqualTo(404);
        assertThat(refusApi.getResponse().getStatus()).isEqualTo(404);
        entityManager.flush();
        entityManager.clear();
        assertThat(siteRepository.findById(site)).isPresent();
        assertThat(contactRepository.findById(c.contactId())).isPresent();
        assertThat(userRepository.findById(c.userId())).isPresent();

        agir(partenaire, "ROLE_ADMIN");
        MvcResult ok = mockMvc.perform(post("/intra/customers/{id}/sites/{sid}/delete", ficheMienne, site)
                .with(user(personnel("ROLE_ADMIN"))).with(csrf())).andReturn();
        assertThat(ok.getResponse().getStatus()).isEqualTo(302);
        entityManager.flush();
        entityManager.clear();
        assertThat(siteRepository.findById(site)).isEmpty();
        assertThat(contactRepository.findById(c.contactId())).isEmpty();
        assertThat(userRepository.findById(c.userId())).isEmpty();
    }

    @Test
    void suppressionDeSiteSansCompteInchangeePourUnUser() throws Exception {
        Long site = siteDe(ficheMienne);

        MvcResult ok = mockMvc.perform(post("/intra/customers/{id}/sites/{sid}/delete", ficheMienne, site)
                .with(user(personnel("ROLE_USER"))).with(csrf())).andReturn();

        assertThat(ok.getResponse().getStatus()).isEqualTo(302);
        entityManager.flush();
        entityManager.clear();
        assertThat(siteRepository.findById(site)).isEmpty();
    }

    @Test
    void enregistrementDeFicheAvecIdentifiantNeVidePasLesContactsNiLesSites() throws Exception {
        Compte c = compte(ficheMienne);
        Long site = siteDe(ficheMienne);

        MvcResult res = mockMvc.perform(post("/intra/customers/save").param("id", String.valueOf(ficheMienne))
                .param("companyName", "Renommee " + marque).with(user(personnel("ROLE_USER"))).with(csrf()))
                .andReturn();

        assertThat(res.getResponse().getStatus()).isEqualTo(302);
        entityManager.flush();
        entityManager.clear();
        assertThat(contactRepository.findById(c.contactId())).isPresent();
        assertThat(siteRepository.findById(site)).isPresent();
        assertThat(customerRepository.findById(ficheMienne).orElseThrow().getCompanyName())
                .isEqualTo("Renommee " + marque);
    }

    @Autowired private SiteRepository siteRepository;

    // ---------- outils ----------

    @SuppressWarnings("unchecked")
    private List<Long> idsDeLaListe(MockHttpServletRequestBuilder requete) throws Exception {
        MvcResult res = mockMvc.perform(requete.with(user(personnel("ROLE_USER")))).andReturn();
        assertThat(res.getResponse().getStatus()).isEqualTo(200);
        List<Customer> clients = (List<Customer>) res.getModelAndView().getModel().get("customers");
        return clients.stream().map(Customer::getId).toList();
    }

    private static void assertIdentiques(MvcResult a, MvcResult b) throws Exception {
        MockHttpServletResponse ra = a.getResponse();
        MockHttpServletResponse rb = b.getResponse();
        assertThat(ra.getStatus()).isEqualTo(rb.getStatus());
        assertThat(ra.getErrorMessage()).isEqualTo(rb.getErrorMessage());
        assertThat(ra.getForwardedUrl()).isEqualTo(rb.getForwardedUrl());
        assertThat(ra.getContentAsString()).isEqualTo(rb.getContentAsString());
        assertThat(ra.getRedirectedUrl()).isEqualTo(rb.getRedirectedUrl());
    }

    private void agir(Long societeId, String role) {
        when(identite.courante()).thenReturn(new IdentiteCourante(1L, Set.of(role), societeId, null, "PARTNER"));
    }

    private static CustomUserDetails personnel(String role) {
        User p = new User();
        p.setEmail("personnel-" + UUID.randomUUID() + "@exemple.org");
        p.setPassword("x");
        p.setFullName("Personnel");
        p.setActive(true);
        p.setRoles(Set.of(new Role(role, role, "ESN")));
        return ComptesDeTest.persister(new CustomUserDetails(p));
    }

    private record Compte(Long contactId, Long userId, String email, String empreinte) {}

    private Compte compte(Long ficheId) {
        Customer client = customerRepository.findById(ficheId).orElseThrow();
        User u = new User();
        u.setEmail("compte-" + UUID.randomUUID() + "@exemple.org");
        u.setPassword("$2a$10$ancienneEmpreinteFictiveAncienneEmpreinteFictiveAnc");
        u.setFullName("Membre");
        u.setActive(true);
        u.setTenant(TenantsDeTest.premier(tenantRepository));
        u.getRoles().add(roleRepository.findByName("CLIENT").orElseGet(() -> roleRepository.save(new Role("CLIENT"))));
        u.setCustomerId(ficheId);
        u = userRepository.saveAndFlush(u);
        Contact c = new Contact();
        c.setFirstName("A");
        c.setLastName("B");
        c.setEmail(u.getEmail());
        c.setCustomer(client);
        c.setUserId(u.getId());
        c = contactRepository.saveAndFlush(c);
        entityManager.flush();
        entityManager.clear();
        return new Compte(c.getId(), u.getId(), u.getEmail(), u.getPassword());
    }

    private Long siteDe(Long ficheId) {
        Site site = new Site();
        site.setName("Site " + marque);
        site.setCustomer(customerRepository.findById(ficheId).orElseThrow());
        return siteRepository.saveAndFlush(site).getId();
    }

    private Compte contactSansCompte(Long ficheId) {
        Customer client = customerRepository.findById(ficheId).orElseThrow();
        Contact c = new Contact();
        c.setFirstName("C");
        c.setLastName("D");
        c.setEmail("sans-compte-" + UUID.randomUUID() + "@exemple.org");
        c.setCustomer(client);
        c = contactRepository.saveAndFlush(c);
        entityManager.flush();
        entityManager.clear();
        return new Compte(c.getId(), null, c.getEmail(), null);
    }

    private Long societe(boolean estPartenaire, boolean estClient) {
        String siren = String.format("8%08d", (System.nanoTime() / 1000 + COMPTEUR.incrementAndGet()) % 100_000_000L);
        Long id = jdbc.queryForObject(
                "INSERT INTO societes_identites (siren, tva, type) VALUES (?, ?, 'CLIENT') RETURNING id", Long.class,
                siren, "FR" + siren);
        if (estPartenaire) {
            jdbc.update("INSERT INTO societe_capacites (societe_id, capacite) VALUES (?, 'PARTENAIRE')", id);
        }
        if (estClient) {
            jdbc.update("INSERT INTO societe_capacites (societe_id, capacite) VALUES (?, 'CLIENT')", id);
        }
        return id;
    }

    private void lier(Long clientId, Long partenaireId) {
        jdbc.update("INSERT INTO liens_clients (client_societe_id, partenaire_societe_id, origine) VALUES (?, ?, 'PARTENAIRE')",
                clientId, partenaireId);
    }

    private Long fiche(String nom, String email) {
        return jdbc.queryForObject(
                "INSERT INTO customers (active, companyname, email) VALUES (true, ?, ?) RETURNING id", Long.class,
                nom, email);
    }

    private void registrer(Long societeId, Long ficheId) {
        jdbc.update("UPDATE societes_identites SET fiche_type = 'customers', fiche_id = ? WHERE id = ?", ficheId,
                societeId);
    }
}
