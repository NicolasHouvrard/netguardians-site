package com.logicielpourtous.agent;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * {@link ReferenceImage} : lecture du tag de l'image du site en place, et validation de version
 * (expression deplacee depuis {@link OrchestrateurDeploiement}, comportement identique).
 */
class ReferenceImageTest {

    private static final String OWNER = "owner";

    @Test
    void tagDuSite_imageDuSiteDuBonProprietaire_renvoieLeTag() {
        assertThat(ReferenceImage.tagDuSite("ghcr.io/owner/site:v1.35", OWNER)).contains("v1.35");
    }

    @Test
    void tagDuSite_autreProprietaire_vide() {
        assertThat(ReferenceImage.tagDuSite("ghcr.io/quelquun/site:v1.35", OWNER)).isEmpty();
        // Le proprietaire doit etre identique, pas seulement un prefixe.
        assertThat(ReferenceImage.tagDuSite("ghcr.io/owner2/site:v1.35", OWNER)).isEmpty();
    }

    @Test
    void tagDuSite_autreDepot_vide() {
        assertThat(ReferenceImage.tagDuSite("ghcr.io/owner/autre:v1.35", OWNER)).isEmpty();
        assertThat(ReferenceImage.tagDuSite("docker.io/owner/site:v1.35", OWNER)).isEmpty();
        assertThat(ReferenceImage.tagDuSite("ghcr.io/owner/site-bis:v1.35", OWNER)).isEmpty();
    }

    @Test
    void tagDuSite_referenceParEmpreinte_vide() {
        assertThat(ReferenceImage.tagDuSite("ghcr.io/owner/site@sha256:" + "a".repeat(64), OWNER)).isEmpty();
        assertThat(ReferenceImage.tagDuSite("ghcr.io/owner/site:v1.35@sha256:" + "a".repeat(64), OWNER))
                .isEmpty();
    }

    @Test
    void tagDuSite_sansTag_vide() {
        assertThat(ReferenceImage.tagDuSite("ghcr.io/owner/site", OWNER)).isEmpty();
        assertThat(ReferenceImage.tagDuSite("ghcr.io/owner/site:", OWNER)).isEmpty();
    }

    @Test
    void tagDuSite_tagInvalide_vide() {
        assertThat(ReferenceImage.tagDuSite("ghcr.io/owner/site:-v1", OWNER)).isEmpty();
        assertThat(ReferenceImage.tagDuSite("ghcr.io/owner/site:v1 v2", OWNER)).isEmpty();
        assertThat(ReferenceImage.tagDuSite("ghcr.io/owner/site:v1:v2", OWNER)).isEmpty();
        // Entrees degenerees : jamais d'exception.
        assertThat(ReferenceImage.tagDuSite(null, OWNER)).isEmpty();
        assertThat(ReferenceImage.tagDuSite("ghcr.io//site:v1", "")).isEmpty();
        assertThat(ReferenceImage.tagDuSite("ghcr.io/null/site:v1", null)).isEmpty();
    }

    @Test
    void versionAutorisee_memesCasQueLAncienneExpression() {
        assertThat(ReferenceImage.versionAutorisee("v1.2.3")).isTrue();
        assertThat(ReferenceImage.versionAutorisee("1.0.0-rc_1")).isTrue();
        assertThat(ReferenceImage.versionAutorisee("a".repeat(128))).isTrue();
        assertThat(ReferenceImage.versionAutorisee("../etc/passwd v1")).isFalse();
        assertThat(ReferenceImage.versionAutorisee("a".repeat(129))).isFalse();
        assertThat(ReferenceImage.versionAutorisee("")).isFalse();
        assertThat(ReferenceImage.versionAutorisee(null)).isFalse();
        assertThat(ReferenceImage.VERSION_AUTORISEE.pattern()).isEqualTo("^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$");
    }
}
