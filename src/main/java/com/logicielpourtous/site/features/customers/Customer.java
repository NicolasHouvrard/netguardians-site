package com.logicielpourtous.site.features.customers;

import java.util.ArrayList;
import java.util.List;

import com.logicielpourtous.site.features.commun.Tenant;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Getter 
@Setter
@NoArgsConstructor
@Table(name = "customers")
public class Customer {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    @NotBlank(message = "Le nom de l'entreprise est obligatoire")
    private String companyName;

    private String contactName;

    @Email(message = "Format d'email invalide")
    private String email;
    private String phone;
    private String website;

    @Column(columnDefinition = "TEXT")
    private String address;

    private boolean active = true;

    /** Fiche cliente — Boolean wrapper pour tolérer les NULL DB */
    @Column(name = "is_customer")
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private Boolean isCustomer = true;

    public boolean isCustomer() { return isCustomer == null || isCustomer; }
    public void setCustomer(boolean v) { this.isCustomer = v; }

    // ── Informations fiscales & légales ──────────────────────────────────────

    @Column(name = "siren", length = 9)
    private String siren;

    @Column(name = "siret", length = 14)
    private String siret;

    @Column(name = "naf_code", length = 6)
    private String nafCode;

    @Column(name = "legal_form", length = 50)
    private String legalForm;

    @Column(name = "rcs_city", length = 100)
    private String rcsCity;

    // ── Zone fiscale / TVA ────────────────────────────────────────────────────

    @Enumerated(EnumType.STRING)
    @Column(name = "fiscal_zone")
    @Getter(AccessLevel.NONE)
    private FiscalZone fiscalZone = FiscalZone.FRANCE;

    @Column(name = "vat_number")
    private String vatNumber;

    public enum FiscalZone {
        FRANCE("France", "TVA française"),
        EU("Union Européenne", "Intracommunautaire"),
        OUTSIDE_EU("Hors Europe", "Export / Exonéré");

        public final String label;
        public final String taxLabel;
        FiscalZone(String label, String taxLabel) { this.label = label; this.taxLabel = taxLabel; }
    }

    public FiscalZone getFiscalZone() {
        return fiscalZone != null ? fiscalZone : FiscalZone.FRANCE;
    }

    @OneToMany(mappedBy = "customer", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("name ASC")
    private List<Site> sites = new ArrayList<>();

    @OneToMany(mappedBy = "customer", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<Contact> contacts = new ArrayList<>();
}