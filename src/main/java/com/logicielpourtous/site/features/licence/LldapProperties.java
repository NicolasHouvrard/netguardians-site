package com.logicielpourtous.site.features.licence;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Reglages du client lldap ; valeurs fournies par l'environnement (LLDAP_URL, LLDAP_SERVICE_USER, LLDAP_SERVICE_PASSWORD). */
@ConfigurationProperties("app.lldap")
class LldapProperties {

    private String url = "";
    private String serviceUser = "";
    private String servicePassword = "";
    private int delaiConnexionMs = 3000;
    private int delaiLectureMs = 5000;

    String getUrl() { return url; }
    void setUrl(String url) { this.url = url; }
    String getServiceUser() { return serviceUser; }
    void setServiceUser(String v) { this.serviceUser = v; }
    String getServicePassword() { return servicePassword; }
    void setServicePassword(String v) { this.servicePassword = v; }
    int getDelaiConnexionMs() { return delaiConnexionMs; }
    void setDelaiConnexionMs(int v) { this.delaiConnexionMs = v; }
    int getDelaiLectureMs() { return delaiLectureMs; }
    void setDelaiLectureMs(int v) { this.delaiLectureMs = v; }

    @Override
    public String toString() {
        return "LldapProperties[url=" + url + "]";
    }
}
