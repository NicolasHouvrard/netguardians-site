package com.logicielpourtous.site.features.theme;

import com.logicielpourtous.site.support.ComptesDeTest;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.commun.TenantRepository;
import com.logicielpourtous.site.features.role.Role;
import com.logicielpourtous.site.features.theme.ThemeService.Origine;
import com.logicielpourtous.site.features.user.User;
import com.logicielpourtous.site.features.user.UserRepository;

/**
 * Ecran d'administration « Apparence » sur la vraie chaine de securite web. Tout est ecrit dans une transaction
 * annulee en fin de test : la table des reglages et le journal reviennent a l'etat initial.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ApparenceControllerTest {

    private static final List<String> HOSTILES = List.of("red;}body{display:none", "url(javascript:alert(1))", "</style>");

    @Autowired private MockMvc mockMvc;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private ThemeService service;
    @Autowired private ApparenceController controleur;
    @Autowired private ThemeReglageRepository reglages;
    @Autowired private ThemeJournalRepository journal;
    @Autowired private JdbcTemplate jdbc;

    private CustomUserDetails admin;
    private long journalInitial;

    @BeforeEach
    void preparer() {
        jdbc.update("DELETE FROM theme_reglages");
        Long n = jdbc.queryForObject("SELECT count(*) FROM theme_journal", Long.class);
        journalInitial = n == null ? 0 : n;
        admin = compte("ADMIN", true);
    }

    // ---------- (a) acces ----------

    @Test
    void anonyme_estRedirige() throws Exception {
        mockMvc.perform(get("/admin/apparence"))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", org.hamcrest.Matchers.endsWith("/login")));
    }

    @Test
    void nonAdmin_recoit403() throws Exception {
        mockMvc.perform(get("/admin/apparence").with(user(compte("USER", true)))).andExpect(status().isForbidden());
    }

    @Test
    void admin_voitUnOngletParGroupe() throws Exception {
        String html = mockMvc.perform(get("/admin/apparence").with(user(admin)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        for (Map.Entry<String, String> g : ThemeValeurs.GROUPES.entrySet()) {
            assertThat(html).contains("data-bs-target=\"#groupe-" + g.getKey() + "\"").contains("id=\"groupe-" + g.getKey() + "\"");
        }
        assertThat(html).contains("Tout réinitialiser").contains("Revenir à la valeur par défaut").contains("hérité");
        assertThat(html).contains("type=\"color\"").contains("type=\"range\"").contains("<select");
        assertThat(html).contains("min=\"12\"").contains("max=\"18\"");
        assertThat(html).contains("hx-post=\"/admin/apparence/apercu\"");
        for (String cle : ThemeValeurs.cles()) {
            assertThat(html).contains("/admin/apparence/" + cle);
        }
    }

    // ---------- (b) CSRF ----------

    private List<MockHttpServletRequestBuilder> tousLesPost() {
        return List.of(
                post("/admin/apparence/couleur-primaire").param("valeur", "#123456"),
                post("/admin/apparence/couleur-primaire/reinitialiser"),
                post("/admin/apparence/reinitialiser"),
                post("/admin/apparence/apercu").param("cle", "couleur-primaire").param("valeur", "#123456"));
    }

    @Test
    void chaquePostSansJeton_estRefuse_etN_ecritRien() throws Exception {
        for (MockHttpServletRequestBuilder req : tousLesPost()) {
            mockMvc.perform(req.with(user(admin))).andExpect(status().isForbidden());
        }
        assertThat(reglages.count()).isZero();
        assertThat(lignesJournal()).isZero();
    }

    @Test
    void chaquePostAvecJeton_estTraite() throws Exception {
        for (MockHttpServletRequestBuilder req : tousLesPost()) {
            int s = mockMvc.perform(req.with(user(admin)).with(csrf())).andReturn().getResponse().getStatus();
            assertThat(s).isNotEqualTo(403).isLessThan(400);
        }
    }

    @Test
    void postHtmxAnonyme_200AvecHxRedirect() throws Exception {
        mockMvc.perform(post("/admin/apparence/couleur-primaire").header("HX-Request", "true").param("valeur", "#123456"))
                .andExpect(status().isOk()).andExpect(header().string("HX-Redirect", "/login"));
        assertThat(reglages.count()).isZero();
    }

    @Test
    void postNonAdminAvecJeton_403_etN_ecritRien() throws Exception {
        mockMvc.perform(post("/admin/apparence/couleur-primaire").param("valeur", "#123456")
                .with(user(compte("USER", true))).with(csrf())).andExpect(status().isForbidden());
        assertThat(reglages.count()).isZero();
    }

    // ---------- (c) enregistrement valide ----------

    @Test
    void enregistrementValide_estVisibleDansLeCss_etMarqueModifie() throws Exception {
        String avant = css();
        MvcResult r = mockMvc.perform(post("/admin/apparence/couleur-primaire").header("HX-Request", "true")
                .param("valeur", "#1A2B3C").with(user(admin)).with(csrf())).andExpect(status().isOk()).andReturn();
        String corps = r.getResponse().getContentAsString();
        assertThat(corps).contains("modifié").contains("#1a2b3c");
        assertThat(css()).isNotEqualTo(avant).contains("--socle-couleur-primaire:#1a2b3c;");
        assertThat(service.reglages().get("couleur-primaire").origine()).isEqualTo(Origine.MODIFIE);
        assertThat(service.reglages().get("couleur-primaire").valeur()).isEqualTo("#1a2b3c");
    }

    @Test
    void enregistrementSansHtmx_redirigeVersLEcran() throws Exception {
        mockMvc.perform(post("/admin/apparence/arrondi").param("valeur", "10").with(user(admin)).with(csrf()))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", org.hamcrest.Matchers.endsWith("/admin/apparence")));
        assertThat(service.reglages().get("arrondi").valeur()).isEqualTo("10");
    }

    @Test
    void identifiantJournaliseVientDeLaSession_jamaisDeLaRequete() throws Exception {
        mockMvc.perform(post("/admin/apparence/arrondi").param("valeur", "10").param("adminId", "999")
                .param("modifiePar", "999").with(user(admin)).with(csrf())).andExpect(status().is3xxRedirection());
        mockMvc.perform(post("/admin/apparence/arrondi/reinitialiser").param("adminId", "999")
                .with(user(admin)).with(csrf())).andExpect(status().is3xxRedirection());
        List<Long> ids = jdbc.queryForList("SELECT modifie_par FROM theme_journal WHERE cle = 'arrondi' ORDER BY id", Long.class);
        assertThat(ids).hasSize(2).containsOnly(admin.getUserId());
        assertThat(admin.getUserId()).isNotNull().isNotEqualTo(999L);
    }

    @Test
    void garde_du_controleur_sans_identifiant_refuse_en_403_et_n_ecrit_rien() {
        // Appel direct : la garde du controleur reste couverte, meme si le filtre de revalidation coupe avant elle.
        CustomUserDetails sansId = compte("ADMIN", false);
        var reponse = new org.springframework.mock.web.MockHttpServletResponse();

        controleur.toutReinitialiser(sansId, null, reponse);

        assertThat(reponse.getStatus()).isEqualTo(403);
        assertThat(reglages.count()).isZero();
        assertThat(lignesJournal()).isZero();
    }

    @Test
    void sansIdentifiantDeSession_refuseEtN_ecritRien() throws Exception {
        // Un administrateur sans compte en base est coupe des le filtre de revalidation (session fermee, renvoi vers la
        // connexion) : le controleur n'est jamais atteint.
        CustomUserDetails sansId = compte("ADMIN", false);
        mockMvc.perform(post("/admin/apparence/arrondi").param("valeur", "10").with(user(sansId)).with(csrf()))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/login"));
        mockMvc.perform(post("/admin/apparence/reinitialiser").with(user(sansId)).with(csrf()))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/login"));
        assertThat(reglages.count()).isZero();
        assertThat(lignesJournal()).isZero();
    }

    // ---------- (d) valeurs hostiles a l'enregistrement ----------

    @Test
    void valeurHostile_400GeneriqueSansRienEcrireNiEchoer() throws Exception {
        String cssAvant = css();
        for (String hostile : HOSTILES) {
            for (String cle : List.of("couleur-primaire", "arrondi", "police", "liste-densite")) {
                MvcResult r = mockMvc.perform(post("/admin/apparence/" + cle).param("valeur", hostile)
                        .with(user(admin)).with(csrf())).andExpect(status().isBadRequest()).andReturn();
                assertThat(r.getResponse().getContentAsString()).doesNotContain(hostile).doesNotContain("display:none");
                r = mockMvc.perform(post("/admin/apparence/" + cle).header("HX-Request", "true").param("valeur", hostile)
                        .with(user(admin)).with(csrf())).andExpect(status().isBadRequest()).andReturn();
                assertThat(r.getResponse().getContentAsString()).doesNotContain(hostile);
            }
        }
        assertThat(reglages.count()).isZero();
        assertThat(lignesJournal()).isZero();
        assertThat(css()).isEqualTo(cssAvant);
    }

    @Test
    void valeurAbsente_400() throws Exception {
        mockMvc.perform(post("/admin/apparence/arrondi").with(user(admin)).with(csrf())).andExpect(status().isBadRequest());
        assertThat(reglages.count()).isZero();
    }

    @Test
    void cleInconnue_refuseeSansEchoNiEcriture() throws Exception {
        String hostile = "<script>alert(1)</script>";
        MvcResult r = mockMvc.perform(post("/admin/apparence/{cle}", hostile).param("valeur", "#123456")
                .with(user(admin)).with(csrf())).andReturn();
        assertThat(r.getResponse().getStatus()).isIn(400, 404);
        assertThat(r.getResponse().getContentAsString()).doesNotContain("<script>alert");
        MvcResult r2 = mockMvc.perform(post("/admin/apparence/inconnue").param("valeur", "#123456")
                .with(user(admin)).with(csrf())).andReturn();
        assertThat(r2.getResponse().getStatus()).isIn(400, 404);
        assertThat(r2.getResponse().getContentAsString()).doesNotContain("inconnue");
        MvcResult r3 = mockMvc.perform(post("/admin/apparence/inconnue/reinitialiser")
                .with(user(admin)).with(csrf())).andReturn();
        assertThat(r3.getResponse().getStatus()).isIn(400, 404);
        assertThat(reglages.count()).isZero();
        assertThat(lignesJournal()).isZero();
    }

    // ---------- (e) apercu ----------

    @Test
    void apercuAvecValeurHostile_aucunStyleNiEcho() throws Exception {
        for (String hostile : HOSTILES) {
            MvcResult r = mockMvc.perform(post("/admin/apparence/apercu").param("cle", "couleur-primaire")
                    .param("valeur", hostile).with(user(admin)).with(csrf())).andReturn();
            String corps = r.getResponse().getContentAsString();
            assertThat(r.getResponse().getStatus()).isLessThan(500);
            assertThat(corps).doesNotContain(hostile).doesNotContain("display:none").doesNotContain("--socle-")
                    .doesNotContain("style=").contains("Aperçu indisponible");
        }
        MvcResult inconnue = mockMvc.perform(post("/admin/apparence/apercu").param("cle", "x<b>").param("valeur", "1")
                .with(user(admin)).with(csrf())).andReturn();
        assertThat(inconnue.getResponse().getContentAsString()).doesNotContain("x<b>").doesNotContain("style=");
        assertThat(reglages.count()).isZero();
        assertThat(lignesJournal()).isZero();
    }

    @Test
    void apercuInegal_cleEtValeurNonAppariees_pasDApercu() throws Exception {
        MvcResult r = mockMvc.perform(post("/admin/apparence/apercu").param("cle", "arrondi").param("cle", "police")
                .param("valeur", "10").with(user(admin)).with(csrf())).andReturn();
        assertThat(r.getResponse().getContentAsString()).doesNotContain("style=").contains("Aperçu indisponible");
    }

    @Test
    void apercuValide_poseLesVariablesNormaliseesEtNePersisteRien() throws Exception {
        String cssAvant = css();
        MvcResult r = mockMvc.perform(post("/admin/apparence/apercu").header("HX-Request", "true")
                .param("cle", "couleur-primaire").param("valeur", "#ABCDEF")
                .param("cle", "arrondi").param("valeur", "7")
                .param("cle", "liste-densite").param("valeur", "aere")
                .with(user(admin)).with(csrf())).andExpect(status().isOk()).andReturn();
        String corps = r.getResponse().getContentAsString();
        assertThat(corps).contains("--socle-couleur-primaire:#abcdef").contains("--socle-arrondi:7px")
                .contains("--socle-liste-cellule-padding:.9rem 1rem").doesNotContain("#ABCDEF");
        assertThat(corps).doesNotContain("<html").doesNotContain("<script");
        assertThat(reglages.count()).isZero();
        assertThat(lignesJournal()).isZero();
        assertThat(css()).isEqualTo(cssAvant);
    }

    // ---------- (f) reinitialisation ----------

    @Test
    void reinitialiserUnReglage_puisTout() throws Exception {
        String cssDefaut = css();
        service.definir(admin.getUserId(), "couleur-primaire", "#111111");
        service.definir(admin.getUserId(), "arrondi", "3");
        assertThat(css()).isNotEqualTo(cssDefaut);

        MvcResult r = mockMvc.perform(post("/admin/apparence/couleur-primaire/reinitialiser").header("HX-Request", "true")
                .with(user(admin)).with(csrf())).andExpect(status().isOk()).andReturn();
        assertThat(r.getResponse().getContentAsString()).contains("id=\"groupe-contenu-general\"");
        assertThat(service.reglages().get("couleur-primaire").origine()).isEqualTo(Origine.HERITE);
        assertThat(service.reglages().get("arrondi").origine()).isEqualTo(Origine.MODIFIE);

        mockMvc.perform(post("/admin/apparence/reinitialiser").with(user(admin)).with(csrf()))
                .andExpect(status().isFound());
        assertThat(reglages.count()).isZero();
        assertThat(css()).isEqualTo(cssDefaut);
    }

    // ---------- (g) echappement ----------

    @Test
    void pageEchappeLeTexteAffiche() throws Exception {
        String html = mockMvc.perform(get("/admin/apparence").with(user(admin)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(html).doesNotContain("th:text").doesNotContain("th:value").doesNotContain("${");
        // Aucun script en ligne : seuls les scripts du layout (src=...) sont presents.
        assertThat(html.replaceAll("(?s)<script[^>]*\\bsrc=[^>]*></script>", "")).doesNotContain("<script");
        // Aucun libelle brut contenant du balisage.
        assertThat(html).doesNotContain("<b>").doesNotContain("onerror=");
        // Les valeurs sont posees en attribut 'value' echappe (ici : texte courant, jamais du HTML libre).
        assertThat(html).contains("value=\"#");
    }

    // ---------- fix : une seule valeur par enregistrement ----------

    @Test
    void enregistrementAvecPlusieursValeurs_400_rienEcrit_cssInchange() throws Exception {
        String cssAvant = css();
        MvcResult r = mockMvc.perform(post("/admin/apparence/couleur-primaire").param("valeur", "#1a2b3c")
                .param("valeur", "#6c757d").with(user(admin)).with(csrf())).andExpect(status().isBadRequest()).andReturn();
        assertThat(r.getResponse().getContentAsString()).doesNotContain("#1a2b3c").doesNotContain("#6c757d");
        mockMvc.perform(post("/admin/apparence/couleur-primaire").header("HX-Request", "true")
                .param("valeur", "#1a2b3c").param("valeur", "#1a2b3c").with(user(admin)).with(csrf()))
                .andExpect(status().isBadRequest());
        assertThat(reglages.count()).isZero();
        assertThat(lignesJournal()).isZero();
        assertThat(css()).isEqualTo(cssAvant);
    }

    @Test
    void enregistrementAvecUneSeuleValeur_estEnregistre() throws Exception {
        mockMvc.perform(post("/admin/apparence/couleur-primaire").param("valeur", "#1a2b3c")
                .with(user(admin)).with(csrf())).andExpect(status().is3xxRedirection());
        assertThat(service.reglages().get("couleur-primaire").valeur()).isEqualTo("#1a2b3c");
        assertThat(lignesJournal()).isEqualTo(1);
    }

    @Test
    void groupeRendu_aucunBoutonDEnregistrementDansUnFormulaireMultiChamps() throws Exception {
        String html = mockMvc.perform(get("/admin/apparence").with(user(admin)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("<button\\b[^>]*>").matcher(html);
        int enregistrer = 0;
        int reinit = 0;
        while (m.find()) {
            String b = m.group();
            java.util.regex.Matcher p = java.util.regex.Pattern.compile("hx-post=\"/admin/apparence/([^\"/]+)(/reinitialiser)?\"").matcher(b);
            if (!p.find()) {
                continue;
            }
            String cible = p.group(1);
            if (cible.equals("apercu") || cible.equals("reinitialiser") && p.group(2) == null) {
                continue; // reinitialisation globale
            }
            if (p.group(2) != null) {
                assertThat(b).contains("hx-params=\"none\"");
                reinit++;
            } else {
                assertThat(b).contains("hx-include=\"closest .apparence-ligne\"").contains("hx-params=\"valeur\"");
                enregistrer++;
            }
        }
        assertThat(enregistrer).isEqualTo(ThemeValeurs.cles().size());
        assertThat(reinit).isEqualTo(ThemeValeurs.cles().size());
        // Aucun <form> ne contient plusieurs champs "valeur".
        java.util.regex.Matcher f = java.util.regex.Pattern.compile("(?s)<form\\b.*?</form>").matcher(html);
        while (f.find()) {
            assertThat(f.group().split("name=\"valeur\"", -1).length - 1).isLessThanOrEqualTo(1);
        }
        // Chaque ligne porte un seul champ "valeur".
        for (String ligne : html.split("class=\"apparence-ligne")) {
            if (ligne.contains("name=\"cle\"")) {
                String corps = ligne.split("(?s)(?=<div class=\"[^\"]*apparence-ligne|<div class=\"col-lg-6)", 2)[0];
                assertThat(corps.split("name=\"valeur\"", -1).length - 1).isLessThanOrEqualTo(1);
            }
        }
    }

    @Test
    void apercuSuitLaCibleDUneReference() throws Exception {
        // topbar-fond herite de couleur-primaire par defaut
        String corps = mockMvc.perform(post("/admin/apparence/apercu").param("cle", "couleur-primaire")
                .param("valeur", "#abcdef").with(user(admin)).with(csrf())).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(corps).contains("--socle-couleur-primaire:#abcdef").contains("--socle-topbar-fond:#abcdef");
    }

    // ---------- palette sombre et apercu a deux volets ----------

    private static String balise(String html, String mode) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("<div\\b[^>]*class=\"apercu-socle\"[^>]*>").matcher(html);
        while (m.find()) {
            if (m.group().contains("data-bs-theme=\"" + mode + "\"")) {
                return m.group();
            }
        }
        return "";
    }

    private static int nombreDeVolets(String html) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("class=\"apercu-socle\"").matcher(html);
        int n = 0;
        while (m.find()) {
            n++;
        }
        return n;
    }

    @Test
    void ecran_montreLeGroupePaletteSombreEtLesDeuxNouvellesClesGenerales() throws Exception {
        String html = mockMvc.perform(get("/admin/apparence").with(user(admin)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(html).contains("Palette sombre").contains("id=\"groupe-sombre\"")
                .contains("Couleur de surface").contains("Mode par défaut du site")
                .contains("Palette sombre : Couleur primaire").contains("id=\"champ-sombre-couleur-surface\"");
        for (String cle : ThemeValeurs.clesSombres()) {
            assertThat(html).contains("/admin/apparence/" + cle);
            assertThat(html).doesNotContain(">" + cle + "<");
        }
    }

    @Test
    void apercu_aDeuxVolets_clairEtSombre() throws Exception {
        String corps = mockMvc.perform(post("/admin/apparence/apercu").param("cle", "arrondi").param("valeur", "7")
                .with(user(admin)).with(csrf())).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(nombreDeVolets(corps)).isEqualTo(2);
        assertThat(balise(corps, "light")).isNotEmpty().contains("--socle-arrondi:7px");
        assertThat(balise(corps, "dark")).isNotEmpty().contains("--socle-arrondi:7px");
        // le volet clair ne porte aucune variable de la palette sombre
        assertThat(balise(corps, "light")).doesNotContain("--socle-sombre-");
        assertThat(balise(corps, "dark")).doesNotContain("--socle-sombre-");
        // la page complete contient aussi les deux volets dans chaque onglet
        String page = mockMvc.perform(get("/admin/apparence").with(user(admin))).andReturn().getResponse().getContentAsString();
        assertThat(nombreDeVolets(page)).isEqualTo(2 * ThemeValeurs.GROUPES.size());
        assertThat(page).doesNotContain("--socle-sombre-");
    }

    @Test
    void apercu_voletSombre_utiliseLesValeursSombresDuFormulaire() throws Exception {
        String corps = mockMvc.perform(post("/admin/apparence/apercu")
                .param("cle", "sombre-couleur-primaire").param("valeur", "#AB12CD")
                .param("cle", "couleur-secondaire").param("valeur", "#0a0b0c")
                .with(user(admin)).with(csrf())).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String sombre = balise(corps, "dark");
        String clair = balise(corps, "light");
        assertThat(sombre).contains("--socle-couleur-primaire:#ab12cd").doesNotContain("--socle-couleur-secondaire:#0a0b0c");
        assertThat(sombre).contains("--socle-liste-ligne-paire:");
        assertThat(clair).doesNotContain("#ab12cd").contains("--socle-couleur-secondaire:#0a0b0c");
    }

    @Test
    void apercu_voletSombre_suitLesReferencesSombres() throws Exception {
        // sombre-tuile-fond herite (par defaut) de sombre-couleur-surface
        String corps = mockMvc.perform(post("/admin/apparence/apercu")
                .param("cle", "sombre-couleur-surface").param("valeur", "#13579b")
                .with(user(admin)).with(csrf())).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(balise(corps, "dark")).contains("--socle-tuile-fond:#13579b");
        assertThat(balise(corps, "light")).doesNotContain("#13579b");
    }

    @Test
    void apercu_valeurInvalide_renvoieLeFragmentErreur() throws Exception {
        for (String cle : List.of("sombre-couleur-fond", "mode-defaut")) {
            String corps = mockMvc.perform(post("/admin/apparence/apercu").param("cle", cle).param("valeur", "red;}body{x")
                    .with(user(admin)).with(csrf())).andReturn().getResponse().getContentAsString();
            assertThat(corps).contains("Aperçu indisponible").doesNotContain("apercu-socle").doesNotContain("--socle-");
        }
    }

    @Test
    void enregistrerUneCleSombre_puisReinitialiser() throws Exception {
        String defaut = css();
        mockMvc.perform(post("/admin/apparence/sombre-couleur-fond").param("valeur", "#102030")
                .with(user(admin)).with(csrf())).andExpect(status().is3xxRedirection());
        assertThat(service.reglages().get("sombre-couleur-fond").origine()).isEqualTo(Origine.MODIFIE);
        String css = css();
        assertThat(css).isNotEqualTo(defaut);
        assertThat(css.substring(css.indexOf("data-bs-theme=dark"))).contains("--socle-couleur-fond:#102030;");
        assertThat(css.substring(0, css.indexOf("data-bs-theme=dark"))).doesNotContain("#102030");

        MvcResult r = mockMvc.perform(post("/admin/apparence/sombre-couleur-fond/reinitialiser").header("HX-Request", "true")
                .with(user(admin)).with(csrf())).andExpect(status().isOk()).andReturn();
        assertThat(r.getResponse().getContentAsString()).contains("id=\"groupe-contenu-sombre\"");
        assertThat(service.reglages().get("sombre-couleur-fond").origine()).isEqualTo(Origine.HERITE);
        assertThat(css()).isEqualTo(defaut);
    }

    @Test
    void toutReinitialiser_remetLesDeuxPalettes() throws Exception {
        String defaut = css();
        service.definir(admin.getUserId(), "couleur-fond", "#111111");
        service.definir(admin.getUserId(), "sombre-couleur-fond", "#222222");
        assertThat(css()).isNotEqualTo(defaut);
        mockMvc.perform(post("/admin/apparence/reinitialiser").with(user(admin)).with(csrf())).andExpect(status().isFound());
        assertThat(reglages.count()).isZero();
        assertThat(css()).isEqualTo(defaut);
    }

    @Test
    void modeDefaut_s_enregistreEtRefuseUneValeurInconnue() throws Exception {
        mockMvc.perform(post("/admin/apparence/mode-defaut").param("valeur", "sombre").with(user(admin)).with(csrf()))
                .andExpect(status().is3xxRedirection());
        assertThat(service.reglages().get("mode-defaut").valeur()).isEqualTo("sombre");
        mockMvc.perform(post("/admin/apparence/mode-defaut").param("valeur", "violet").with(user(admin)).with(csrf()))
                .andExpect(status().isBadRequest());
        assertThat(service.reglages().get("mode-defaut").valeur()).isEqualTo("sombre");
    }

    @Test
    void chaqueCleDuTheme_aUnLibelleFrancais() {
        assertThat(ThemeValeurs.cles()).hasSize(44);
        for (String cle : ThemeValeurs.cles()) {
            assertThat(ApparenceController.LIBELLES.get(cle)).as(cle).isNotBlank().isNotEqualTo(cle);
        }
    }

    @Test
    void voletsCollantsSeulementAPartirDeXxl_etTitresDeVolets() throws Exception {
        String gabarit = java.nio.file.Files.readString(java.nio.file.Path.of("src/main/resources/templates/admin/apparence-groupe.html"));
        assertThat(gabarit).doesNotContain("class=\"position-sticky\"").doesNotContain("position-sticky")
                .contains("@media (min-width: 1400px)").contains("position: sticky");
        String corps = mockMvc.perform(post("/admin/apparence/apercu").param("cle", "arrondi").param("valeur", "7")
                .with(user(admin)).with(csrf())).andReturn().getResponse().getContentAsString();
        assertThat(corps).contains(">Clair</h4>").contains(">Sombre</h4>");
    }

    // ---------- utilitaires ----------

    private String css() throws Exception {
        return mockMvc.perform(get("/css/theme.css")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private long lignesJournal() {
        Long n = jdbc.queryForObject("SELECT count(*) FROM theme_journal", Long.class);
        return (n == null ? 0 : n) - journalInitial;
    }

    private CustomUserDetails compte(String role, boolean persiste) {
        Tenant tenant = new Tenant();
        tenant.setName("Test Tenant");
        tenant.setSchemaName("test_tenant_" + UUID.randomUUID());
        tenant = tenantRepository.save(tenant);

        User u = new User();
        u.setEmail("apparence-test-" + UUID.randomUUID() + "@logicielpourtous.com");
        u.setPassword("test");
        u.setFullName("Test " + role);
        u.setActive(true);
        u.setTenant(tenant);
        if (!persiste) {
            u.setRoles(Set.of(new Role(role, role, "ESN")));
            return new CustomUserDetails(u);
        }
        // Ligne reelle (identifiant reel) ; la copie portant le role n'est jamais persistee.
        Long id = userRepository.saveAndFlush(u).getId();
        User copie = new User();
        org.springframework.test.util.ReflectionTestUtils.setField(copie, "id", id);
        copie.setEmail(u.getEmail());
        copie.setPassword("test");
        copie.setFullName(u.getFullName());
        copie.setActive(true);
        copie.setTenant(tenant);
        copie.setRoles(Set.of(new Role(role, role, "ESN")));
        return ComptesDeTest.persister(new CustomUserDetails(copie));
    }
}
