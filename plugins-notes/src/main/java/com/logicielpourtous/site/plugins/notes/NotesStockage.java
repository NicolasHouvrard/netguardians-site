package com.logicielpourtous.site.plugins.notes;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Stockage de demonstration, en memoire de processus et borne : 50 notes par cle (partenaire, utilisateur, societe cliente),
 * 500 caracteres par note (apres normalisation des fins de ligne), 20 cles par utilisateur, 1000 cles au plus. Les donnees sont perdues a l'arret ou a la mise a jour a chaud du
 * plugin. Les cles ne viennent jamais d'une valeur libre : l'appelant fournit un identifiant numerique deja valide.
 */
@Component
public class NotesStockage {

	static final int NOTES_PAR_CLE = 50;
	static final int LONGUEUR_MAX = 500;
	static final int CLES_MAX = 1000;
	static final int CLES_PAR_UTILISATEUR = 20;

	private record Cle(long partenaire, long user, long client) {
	}

	private record Note(long ordre, String texte) {
	}

	private final Map<Cle, List<Note>> notes = new HashMap<>();
	private long ordre;

	/** Notes de ce client pour cet utilisateur chez ce partenaire, de la plus ancienne a la plus recente. */
	public synchronized List<String> lister(long partenaire, long user, long client) {
		return notes.getOrDefault(new Cle(partenaire, user, client), List.of()).stream().map(Note::texte).toList();
	}

	/**
	 * Ajoute une note ; faux si le texte est vide ou trop long, ou si une limite est atteinte (50 notes par cle,
	 * 20 cles par utilisateur verifiees AVANT les 1000 cles globales, pour qu'un seul utilisateur ne puisse pas les epuiser).
	 */
	public synchronized boolean ajouter(long partenaire, long user, long client, String texte) {
		if (texte == null) {
			return false;
		}
		// Fins de ligne normalisees (CRLF -> LF) AVANT le controle de longueur : un navigateur envoie CRLF.
		texte = texte.replace("\r\n", "\n");
		if (texte.isBlank() || texte.length() > LONGUEUR_MAX) {
			return false;
		}
		Cle cle = new Cle(partenaire, user, client);
		List<Note> liste = notes.get(cle);
		if (liste == null) {
			if (notes.keySet().stream().filter(c -> c.user() == user).count() >= CLES_PAR_UTILISATEUR
					|| notes.size() >= CLES_MAX) {
				return false;
			}
			liste = new ArrayList<>();
			notes.put(cle, liste);
		}
		if (liste.size() >= NOTES_PAR_CLE) {
			return false;
		}
		liste.add(new Note(++ordre, texte));
		return true;
	}

	/** Nombre total de notes de cet utilisateur chez ce partenaire, tous clients confondus. */
	public synchronized int total(long partenaire, long user) {
		return toutes(partenaire, user).size();
	}

	/** Les {@code n} notes les plus recentes de cet utilisateur chez ce partenaire, la plus recente d'abord. */
	public synchronized List<String> dernieres(long partenaire, long user, int n) {
		return toutes(partenaire, user).stream().sorted(Comparator.comparingLong(Note::ordre).reversed()).limit(n)
			.map(Note::texte).toList();
	}

	private List<Note> toutes(long partenaire, long user) {
		List<Note> resultat = new ArrayList<>();
		notes.forEach((c, l) -> {
			if (c.partenaire() == partenaire && c.user() == user) {
				resultat.addAll(l);
			}
		});
		return resultat;
	}
}
