package com.logicielpourtous.site.features.user;

import jakarta.persistence.*;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.Set;

import com.logicielpourtous.site.features.commun.Tenant;
import com.logicielpourtous.site.features.role.Role;

@Entity
@Table(name = "users",  schema = "public")
public class User implements java.io.Serializable {

    private static final long serialVersionUID = 1L;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(unique = true, nullable = false)
    private String email;

    @Column(nullable = false)
    private String password;

    @Column(name = "full_name")
    private String fullName;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    /** Lien vers le Customer (schéma tenant) — null pour les utilisateurs internes */
    @Column(name = "customer_id")
    private Long customerId;

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "tenant_id", nullable = false)
    private Tenant tenant;

    @ManyToMany(fetch = FetchType.EAGER)
    @JoinTable(
        name = "users_roles",
        joinColumns = @JoinColumn(name = "user_id"),
        inverseJoinColumns = @JoinColumn(name = "role_id")
    )
    private Set<Role> roles = new HashSet<>();

    @Column(nullable = false, columnDefinition = "boolean DEFAULT true")
    private boolean active = true;

    public boolean isActive() { return active; }

    /** Tout changement explicite de l'etat actif clot l'invitation en attente (voir {@link #invitationEnAttente}). */
    public void setActive(boolean active) {
        this.active = active;
        this.invitationEnAttente = false;
    }

    @Column(name = "must_change_password")
    private Boolean mustChangePassword = false;

    public boolean isMustChangePassword() { return Boolean.TRUE.equals(mustChangePassword); }
    public void setMustChangePassword(boolean mustChangePassword) { this.mustChangePassword = mustChangePassword; }

    @Column(name = "email_verification_token")
    private String emailVerificationToken;

    public String getEmailVerificationToken() { return emailVerificationToken; }
    public void setEmailVerificationToken(String emailVerificationToken) { this.emailVerificationToken = emailVerificationToken; }

    /** Mode d'affichage choisi : {@code clair}, {@code sombre}, {@code auto} ; nul tant que rien n'est choisi. */
    @Column(name = "mode_affichage", length = 8)
    private String modeAffichage;

    public String getModeAffichage() { return modeAffichage; }
    public void setModeAffichage(String modeAffichage) { this.modeAffichage = modeAffichage; }

    /** Adresse relative choisie comme page d'accueil ; nulle tant que rien n'est choisi. */
    @Column(name = "page_accueil", length = 255)
    private String pageAccueil;

    public String getPageAccueil() { return pageAccueil; }
    public void setPageAccueil(String pageAccueil) { this.pageAccueil = pageAccueil; }

    @Column(name = "last_login_ip", length = 45)
    private String lastLoginIp;

    public String getLastLoginIp() { return lastLoginIp; }
    public void setLastLoginIp(String lastLoginIp) { this.lastLoginIp = lastLoginIp; }

    @Column(name = "reset_token")
    private String resetToken;

    @Column(name = "reset_token_expires_at")
    private LocalDateTime resetTokenExpiresAt;

    public String getResetToken() { return resetToken; }
    public void setResetToken(String resetToken) { this.resetToken = resetToken; }
    public LocalDateTime getResetTokenExpiresAt() { return resetTokenExpiresAt; }
    public void setResetTokenExpiresAt(LocalDateTime resetTokenExpiresAt) { this.resetTokenExpiresAt = resetTokenExpiresAt; }
    // --- LE GETTER MANQUANT ---
    public Set<Role> getRoles() {
        return roles;
    }

    public LocalDateTime getCreatedAt() { return createdAt; }

    /**
     * Date a laquelle l'e-mail du compte a ete verifie (ou le compte active par l'equipe). Jamais effacee : un
     * compte verifie puis desactive reste verifie, meme s'il recoit un nouveau jeton de verification. Un compte
     * enregistre ACTIF est considere verifie (voir {@link #marquerVerifieSiActif()}).
     */
    @Column(name = "email_verified_at")
    private LocalDateTime emailVerifiedAt;

    public LocalDateTime getEmailVerifiedAt() { return emailVerifiedAt; }

    /** Marque l'e-mail verifie maintenant, sauf s'il l'etait deja (la premiere date est conservee). */
    public void marquerEmailVerifie() {
        if (emailVerifiedAt == null) {
            emailVerifiedAt = LocalDateTime.now();
        }
    }

    /**
     * Annule la marque posee a la creation par {@link #marquerVerifieSiActif()} pour un compte qui nait en
     * attente de verification (inscription autonome). A n'appeler QUE dans la transaction qui cree le compte.
     */
    public void creeNonVerifie() {
        this.active = false;
        this.emailVerifiedAt = null;
    }

    /**
     * Compte ouvert seulement par la connexion unique (administrateur federe) : aucun mot de passe local ne peut lui
     * etre pose (reinitialisation, changement) et son adresse ne peut pas etre changee.
     */
    @Column(name = "sso_seulement", nullable = false)
    private boolean ssoSeulement;

    public boolean isSsoSeulement() { return ssoSeulement; }
    public void setSsoSeulement(boolean ssoSeulement) { this.ssoSeulement = ssoSeulement; }

    /**
     * Compte cree a la demande du Maitre et pas encore ouvert : inactif jusqu'a la premiere connexion par la connexion
     * unique avec cette adresse verifiee, qui l'active et efface cette marque.
     */
    @Column(name = "invitation_en_attente", nullable = false)
    private boolean invitationEnAttente;

    public boolean isInvitationEnAttente() { return invitationEnAttente; }

    /** Met le compte en attente de sa premiere connexion : inactif, invitation en attente, adresse non verifiee. */
    public void creeEnAttenteInvitation() {
        this.active = false;
        this.invitationEnAttente = true;
        this.emailVerifiedAt = null;
    }

    /**
     * Premiere connexion d'un compte en attente (ouvert seulement par la connexion unique) : actif, invitation close,
     * adresse verifiee.
     *
     * @throws IllegalStateException si le compte n'est pas un compte inactif en attente de connexion unique
     */
    public void activerInvitation() {
        if (!invitationEnAttente || !ssoSeulement || active) {
            throw new IllegalStateException("Ce compte n'est pas en attente d'activation.");
        }
        this.active = true;
        this.invitationEnAttente = false;
        marquerEmailVerifie();
    }

    /** Vrai si {@link #changerEmail} refuserait cette adresse (compte de la connexion unique, adresse differente). */
    public boolean changementEmailInterdit(String nouvelleAdresse) {
        return ssoSeulement && nouvelleAdresse != null && !nouvelleAdresse.equalsIgnoreCase(email);
    }

    /** Etat actif tel qu'en base (chargement ou derniere ecriture) : seule une activation vaut verification. */
    @Transient
    private transient boolean actifAuChargement;

    @PostLoad
    @PostPersist
    @PostUpdate
    protected void onLoad() {
        this.actifAuChargement = active;
    }

    /**
     * Change l'adresse du compte. Une nouvelle adresse n'est pas verifiee : la date de verification est effacee.
     *
     * @throws IllegalStateException pour un compte ouvert seulement par la connexion unique
     */
    public void changerEmail(String nouvelleAdresse) {
        if (nouvelleAdresse == null || nouvelleAdresse.equalsIgnoreCase(email)) {
            return;
        }
        if (ssoSeulement) {
            throw new IllegalStateException("L'adresse de ce compte ne peut pas etre changee.");
        }
        this.email = nouvelleAdresse;
        this.emailVerifiedAt = null;
    }

    @PrePersist
    protected void onCreate() {
        this.createdAt = LocalDateTime.now();
        marquerVerifieSiActif();
    }

    @PreUpdate
    protected void onUpdate() {
        // Activation (inactif au chargement, actif maintenant) : verification ou activation par l'equipe.
        if (!actifAuChargement) {
            marquerVerifieSiActif();
        }
    }

    /** Tout compte enregistre actif a sa creation ou lors de son activation est verifie. */
    private void marquerVerifieSiActif() {
        if (active) {
            marquerEmailVerifie();
        }
    }

    public void setRoles(Set<Role> roles) {
        this.roles = roles;
    }

    // Getters et Setters (indispensables pour Spring)
    public Long getId() { return id; }
    public Long getCustomerId() { return customerId; }
    public void setCustomerId(Long customerId) { this.customerId = customerId; }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
    public String getPassword() { return password; }
    public void setPassword(String password) { this.password = password; }
    public String getFullName() { return fullName; }
    public void setFullName(String fullName) { this.fullName = fullName; }

    // Getter
    public Tenant getTenant() {
        return tenant;
    }

    // Setter
    public void setTenant(Tenant tenant) {
        this.tenant = tenant;
    }
}