package com.logicielpourtous.site.features.clients;

import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import org.springframework.stereotype.Component;

import com.logicielpourtous.site.features.identite.SocieteIdentite;
import com.logicielpourtous.site.features.identite.SocieteIdentiteRepository;
import com.logicielpourtous.site.sdk.AnnuaireClientsContrat.ContactFiche;
import com.logicielpourtous.site.sdk.AnnuaireClientsContrat.FicheDetaillee;
import com.logicielpourtous.site.sdk.AnnuaireClientsContrat.FiscaliteFiche;
import com.logicielpourtous.site.sdk.AnnuaireClientsContrat.IdentiteFiche;
import com.logicielpourtous.site.sdk.AnnuaireClientsContrat.SiteFiche;

import jakarta.persistence.EntityManager;

/**
 * Lectures de la fiche d'une societe cliente offertes aux plugins. La societe est convertie en fiche {@code customers}
 * par le registre, puis {@link FicheAcces#exigerLecture} decide ; toute cause de refus donne la meme
 * {@link SecurityException}. Lecture SQL de {@code customers}, {@code contacts} et {@code sites} : le module
 * {@code customers} depend de {@code clients}, pas l'inverse (meme choix que {@link SocieteIdentiteRepository}).
 * Ne retourne jamais de donnee de connexion (mot de passe, jeton, identifiant de compte).
 */
@Component
class LecturesFicheSociete {

    private static final String REFUS = "Accès refusé.";
    private static final TraceAccesFiche.Provenance PROVENANCE = TraceAccesFiche.Provenance.PLUGIN;

    private final FicheAcces acces;
    private final SocieteIdentiteRepository registre;
    private final EntityManager em;

    LecturesFicheSociete(FicheAcces acces, SocieteIdentiteRepository registre, EntityManager em) {
        this.acces = acces;
        this.registre = registre;
        this.em = em;
    }

    Optional<FicheDetaillee> ficheDetaillee(Long clientSocieteId) {
        Long ficheId = ficheAutorisee(clientSocieteId);
        List<?> lignes = em.createNativeQuery("""
                SELECT companyname, contactname, email, phone, website, address, siren, siret, naf_code, legal_form,
                       rcs_city, fiscal_zone, vat_number
                FROM customers WHERE id = :id
                """).setParameter("id", ficheId).getResultList();
        if (lignes.isEmpty()) {
            return Optional.empty();
        }
        Object[] l = (Object[]) lignes.get(0);
        IdentiteFiche identite = new IdentiteFiche(texte(l[0]), texte(l[1]), texte(l[2]), texte(l[3]), texte(l[4]),
                texte(l[5]));
        String zone = l[11] == null ? "FRANCE" : l[11].toString();
        FiscaliteFiche fiscalite = new FiscaliteFiche(texte(l[6]), texte(l[7]), texte(l[8]), texte(l[9]), texte(l[10]),
                zone, texte(l[12]));
        return Optional.of(new FicheDetaillee(clientSocieteId, identite, fiscalite));
    }

    List<ContactFiche> contacts(Long clientSocieteId) {
        Long ficheId = ficheAutorisee(clientSocieteId);
        List<?> lignes = em.createNativeQuery("""
                SELECT id, firstname, lastname, email, phone, "position"
                FROM contacts WHERE customer_id = :id ORDER BY id
                """).setParameter("id", ficheId).getResultList();
        return lignes.stream().map(o -> {
            Object[] l = (Object[]) o;
            String nom = Stream.of(texte(l[1]), texte(l[2])).filter(s -> s != null && !s.isBlank())
                    .map(String::strip).reduce((a, b) -> a + " " + b).orElse(null);
            return new ContactFiche(((Number) l[0]).longValue(), nom, texte(l[3]), texte(l[4]), texte(l[5]));
        }).toList();
    }

    List<SiteFiche> sites(Long clientSocieteId) {
        Long ficheId = ficheAutorisee(clientSocieteId);
        List<?> lignes = em.createNativeQuery("""
                SELECT id, name, address, zip_code, city, country
                FROM sites WHERE customer_id = :id ORDER BY name, id
                """).setParameter("id", ficheId).getResultList();
        return lignes.stream().map(o -> {
            Object[] l = (Object[]) o;
            String codeVille = Stream.of(texte(l[3]), texte(l[4])).filter(s -> s != null && !s.isBlank())
                    .map(String::strip).reduce((a, b) -> a + " " + b).orElse(null);
            String adresse = Stream.of(texte(l[2]), codeVille, texte(l[5])).filter(s -> s != null && !s.isBlank())
                    .map(String::strip).reduce((a, b) -> a + ", " + b).orElse(null);
            return new SiteFiche(((Number) l[0]).longValue(), texte(l[1]), adresse);
        }).toList();
    }

    /**
     * Fiche {@code customers} de la societe cliente, apres controle de la regle. Societe nulle, inconnue, sans fiche,
     * identite absente ou fiche d'un autre partenaire : meme refus.
     */
    private Long ficheAutorisee(Long clientSocieteId) {
        try {
            // Refus decides ici (avant la regle) : traces par le meme point que les refus de la regle.
            if (clientSocieteId == null) {
                acces.refuserLecture(null, PROVENANCE);
            }
            SocieteIdentite societe = registre.findById(clientSocieteId).orElse(null);
            if (societe == null || !FicheAcces.FICHE_TYPE.equals(societe.getFicheType())
                    || societe.getFicheId() == null) {
                acces.refuserLecture(clientSocieteId, PROVENANCE);
            }
            acces.exigerLecture(societe.getFicheId(), PROVENANCE);
            return societe.getFicheId();
        }
        catch (AccesRefuseException e) {
            throw new SecurityException(REFUS);
        }
    }

    private static String texte(Object o) {
        return o == null ? null : o.toString();
    }
}
