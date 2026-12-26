package com.logicielpourtous.site.features.pages;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Test pur : les adresses et cibles du menu du site sont restreintes aux formes attendues. */
class MenuItemTest {

    private static MenuItem avecUrl(String url) {
        MenuItem item = new MenuItem();
        item.setUrl(url);
        return item;
    }

    @Test
    void cheminDuSite_accepte() {
        assertThat(avecUrl("/blog").getResolvedUrl()).isEqualTo("/blog");
        assertThat(avecUrl("/").getResolvedUrl()).isEqualTo("/");
        assertThat(avecUrl("/a/b?x=1#y").getResolvedUrl()).isEqualTo("/a/b?x=1#y");
    }

    @Test
    void ancre_acceptee() {
        assertThat(avecUrl("#contact").getResolvedUrl()).isEqualTo("#contact");
    }

    @Test
    void httpEtHttps_acceptes() {
        assertThat(avecUrl("http://exemple.fr/x").getResolvedUrl()).isEqualTo("http://exemple.fr/x");
        assertThat(avecUrl("https://exemple.fr/x").getResolvedUrl()).isEqualTo("https://exemple.fr/x");
        assertThat(avecUrl("HTTPS://exemple.fr").getResolvedUrl()).isEqualTo("HTTPS://exemple.fr");
    }

    @Test
    void mailtoEtTel_acceptes() {
        assertThat(avecUrl("mailto:a@b.fr").getResolvedUrl()).isEqualTo("mailto:a@b.fr");
        assertThat(avecUrl("tel:+33102030405").getResolvedUrl()).isEqualTo("tel:+33102030405");
    }

    @Test
    void schemaNonAttendu_donneDiese() {
        String[] adresses = {
                "javascript:alert(1)", "JavaScript:alert(1)", "JAVASCRIPT:alert(1)",
                " javascript:alert(1)", "\tjavascript:alert(1)", "java\tscript:alert(1)",
                "java\nscript:alert(1)", "\u0001javascript:alert(1)", "data:text/html,x",
                "vbscript:x", "ftp://exemple.fr", "exemple.fr", "blog", "file:///etc/passwd"
        };
        for (String adresse : adresses) {
            assertThat(avecUrl(adresse).getResolvedUrl()).as(adresse).isEqualTo("#");
        }
    }

    @Test
    void adresseAvecEspaceOuControle_donneDiese() {
        assertThat(avecUrl("/blog article").getResolvedUrl()).isEqualTo("#");
        assertThat(avecUrl("/blog ").getResolvedUrl()).isEqualTo("#");
        assertThat(avecUrl("https://exemple.fr/\n").getResolvedUrl()).isEqualTo("#");
        assertThat(avecUrl("/blog\u0000").getResolvedUrl()).isEqualTo("#");
        assertThat(avecUrl("/blog\u00a0x").getResolvedUrl()).isEqualTo("#");
    }

    @Test
    void deuxBarresInitiales_donneDiese() {
        assertThat(avecUrl("//hote").getResolvedUrl()).isEqualTo("#");
        assertThat(avecUrl("/\\hote").getResolvedUrl()).isEqualTo("#");
    }

    @Test
    void adresseVide_replieSurLaPageLiee_puisDiese() {
        MenuItem item = new MenuItem();
        assertThat(item.getResolvedUrl()).isEqualTo("#");
        item.setUrl("  ");
        assertThat(item.getResolvedUrl()).isEqualTo("#");

        PublicPage page = new PublicPage();
        page.setSlug("tarifs");
        item.setLinkedPage(page);
        item.setUrl("");
        assertThat(item.getResolvedUrl()).isEqualTo("/tarifs");
        item.setUrl(null);
        assertThat(item.getResolvedUrl()).isEqualTo("/tarifs");
    }

    @Test
    void cibleInconnue_donneSelf() {
        MenuItem item = new MenuItem();
        item.setTarget("_top");
        assertThat(item.getTarget()).isEqualTo("_self");
        item.setTarget("javascript:x");
        assertThat(item.getTarget()).isEqualTo("_self");
        item.setTarget(null);
        assertThat(item.getTarget()).isEqualTo("_self");
        item.setTarget("_self");
        assertThat(item.getTarget()).isEqualTo("_self");
    }

    @Test
    void cibleBlank_conservee() {
        MenuItem item = new MenuItem();
        item.setTarget("_blank");
        assertThat(item.getTarget()).isEqualTo("_blank");
    }
}
