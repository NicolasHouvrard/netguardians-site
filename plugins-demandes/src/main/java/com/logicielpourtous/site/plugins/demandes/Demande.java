package com.logicielpourtous.site.plugins.demandes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Version;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * Une demande d'un client à son partenaire. Table {@code plugin_demandes.demande} (le schéma par défaut est posé par le
 * noyau). Les identifiants de société et d'utilisateur sont de simples valeurs : aucune clé étrangère vers le cœur.
 */
@Entity
@Table(name = "demande")
public class Demande {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	/** Référence lisible {@code D-AAAA-NNNNNN}, unique (formatée par le service à partir de la séquence). */
	@Column(nullable = false, unique = true, length = 20)
	private String reference;

	/** Société propriétaire de la demande (le partenaire). */
	@Column(name = "partenaire_societe_id", nullable = false)
	private Long partenaireSocieteId;

	/** Société cliente ; nulle tant que la demande n'est pas rattachée. */
	@Column(name = "client_societe_id")
	private Long clientSocieteId;

	@Column(name = "demandeur_nom", length = 200)
	private String demandeurNom;

	@Column(name = "demandeur_email", length = 254)
	private String demandeurEmail;

	@Column(name = "demandeur_telephone", length = 40)
	private String demandeurTelephone;

	@Column(nullable = false, length = 200)
	private String titre;

	@Column(nullable = false, length = 10000)
	private String description;

	/** Texte extensible (forme {@code [A-Z][A-Z0-9_]{0,49}}, vérifiée par la base) ; valeurs de base : {@link TypeDemande}. */
	@Column(nullable = false, length = 50)
	private String type = TypeDemande.AUTRE.name();

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private CanalDemande canal;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private PrioriteDemande priorite = PrioriteDemande.NORMALE;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private StatutDemande statut = StatutDemande.NOUVELLE;

	/** Utilisateur qui a saisi la demande ; nul pour le formulaire web. */
	@Column(name = "cree_par_user_id")
	private Long creeParUserId;

	@Column(name = "assigne_user_id")
	private Long assigneUserId;

	/** Verrou optimiste : une mise à jour faite sur un état périmé échoue au lieu d'écraser une modification concurrente. */
	@Version
	@Column(nullable = false)
	private long version;

	@Column(name = "cree_le", nullable = false)
	private Instant creeLe;

	@Column(name = "maj_le", nullable = false)
	private Instant majLe;

	protected Demande() {
	}

	public Demande(String reference, Long partenaireSocieteId, String titre, String description, CanalDemande canal) {
		this.reference = reference;
		this.partenaireSocieteId = partenaireSocieteId;
		this.titre = titre;
		this.description = description;
		this.canal = canal;
	}

	@PrePersist
	void avantCreation() {
		Instant maintenant = Instant.now();
		if (creeLe == null) {
			creeLe = maintenant;
		}
		majLe = maintenant;
	}

	@PreUpdate
	void avantMiseAJour() {
		majLe = Instant.now();
	}

	/**
	 * Marque une activité (message ajouté) : modifie la demande pour que la version avance. Une annulation ou un autre
	 * message concurrent devient alors un conflit de version détecté AVANT l'insertion du message.
	 */
	public void marquerActivite() {
		this.majLe = Instant.now();
	}

	public Long getId() {
		return id;
	}

	public String getReference() {
		return reference;
	}

	public Long getPartenaireSocieteId() {
		return partenaireSocieteId;
	}

	public Long getClientSocieteId() {
		return clientSocieteId;
	}

	public void setClientSocieteId(Long clientSocieteId) {
		this.clientSocieteId = clientSocieteId;
	}

	public String getDemandeurNom() {
		return demandeurNom;
	}

	public void setDemandeurNom(String demandeurNom) {
		this.demandeurNom = demandeurNom;
	}

	public String getDemandeurEmail() {
		return demandeurEmail;
	}

	public void setDemandeurEmail(String demandeurEmail) {
		this.demandeurEmail = demandeurEmail;
	}

	public String getDemandeurTelephone() {
		return demandeurTelephone;
	}

	public void setDemandeurTelephone(String demandeurTelephone) {
		this.demandeurTelephone = demandeurTelephone;
	}

	public String getTitre() {
		return titre;
	}

	public void setTitre(String titre) {
		this.titre = titre;
	}

	public String getDescription() {
		return description;
	}

	public void setDescription(String description) {
		this.description = description;
	}

	public String getType() {
		return type;
	}

	public void setType(String type) {
		this.type = type;
	}

	public CanalDemande getCanal() {
		return canal;
	}

	public PrioriteDemande getPriorite() {
		return priorite;
	}

	public void setPriorite(PrioriteDemande priorite) {
		this.priorite = priorite;
	}

	public StatutDemande getStatut() {
		return statut;
	}

	public void setStatut(StatutDemande statut) {
		this.statut = statut;
	}

	public Long getCreeParUserId() {
		return creeParUserId;
	}

	public void setCreeParUserId(Long creeParUserId) {
		this.creeParUserId = creeParUserId;
	}

	public Long getAssigneUserId() {
		return assigneUserId;
	}

	public void setAssigneUserId(Long assigneUserId) {
		this.assigneUserId = assigneUserId;
	}

	public Instant getCreeLe() {
		return creeLe;
	}

	public Instant getMajLe() {
		return majLe;
	}

}
