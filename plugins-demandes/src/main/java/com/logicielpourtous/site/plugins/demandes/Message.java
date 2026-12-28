package com.logicielpourtous.site.plugins.demandes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * Un message d'une demande (texte brut). Table {@code plugin_demandes.message}. La demande est référencée par son
 * identifiant (pas de relation chargée) : le service vérifie d'abord que la demande appartient au partenaire courant.
 */
@Entity
@Table(name = "message")
public class Message {

	/** Libellés constants d'auteur (rôle) : jamais un nom saisi ni une donnée d'identité. {@code SYSTEME} = journal d'audit. */
	public static final String AUTEUR_SYSTEME = "Système";

	public static final String AUTEUR_PARTENAIRE = "Partenaire";

	public static final String AUTEUR_CLIENT = "Client";

	/** Dernière entrée du journal d'une demande dont le journal est plein (texte constant, sans donnée saisie). */
	public static final String JOURNAL_SATURE = "Journal saturé : les actions suivantes ne sont plus journalisées.";

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "demande_id", nullable = false)
	private Long demandeId;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 10)
	private VisibiliteMessage visibilite;

	/** Nul pour un message d'un demandeur inconnu (formulaire web). */
	@Column(name = "auteur_user_id")
	private Long auteurUserId;

	@Column(name = "auteur_nom", length = 200)
	private String auteurNom;

	@Column(nullable = false, length = 5000)
	private String contenu;

	@Column(name = "cree_le", nullable = false)
	private Instant creeLe;

	protected Message() {
	}

	public Message(Long demandeId, VisibiliteMessage visibilite, String contenu) {
		this.demandeId = demandeId;
		this.visibilite = visibilite;
		this.contenu = contenu;
	}

	@PrePersist
	void avantCreation() {
		if (creeLe == null) {
			creeLe = Instant.now();
		}
	}

	public Long getId() {
		return id;
	}

	public Long getDemandeId() {
		return demandeId;
	}

	public VisibiliteMessage getVisibilite() {
		return visibilite;
	}

	public Long getAuteurUserId() {
		return auteurUserId;
	}

	public void setAuteurUserId(Long auteurUserId) {
		this.auteurUserId = auteurUserId;
	}

	public String getAuteurNom() {
		return auteurNom;
	}

	public void setAuteurNom(String auteurNom) {
		this.auteurNom = auteurNom;
	}

	public String getContenu() {
		return contenu;
	}

	public Instant getCreeLe() {
		return creeLe;
	}

}
