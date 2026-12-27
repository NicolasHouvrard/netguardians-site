package com.logicielpourtous.site.plugins.notes;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Stockage de demonstration, en memoire de processus et borne : 50 notes par cle (utilisateur, societe cliente),
 * 500 caracteres par note, 1000 cles au plus. Les donnees sont perdues a l'arret ou a la mise a jour a chaud du
 * plugin. Les cles ne viennent jamais d'une valeur libre : l'appelant fournit un identifiant numerique deja valide.
 */
@Component
public class NotesStockage {

	static final int NOTES_PAR_CLE = 50;
	static final int LONGUEUR_MAX = 500;
	static final int CLES_MAX = 1000;

	private record Note(long ordre, long client, String texte) {
	}

	private final Map<String, List<Note>> notes = new HashMap<>();
	private long ordre;

	private static String cle(long user, long client) {
		return user + ":" + client;
	}

	/** Notes de ce client pour cet utilisateur, de la plus ancienne a la plus recente. */
	public synchronized List<String> lister(long user, long client) {
		return notes.getOrDefault(cle(user, client), List.of()).stream().map(Note::texte).toList();
	}

	/** Ajoute une note ; faux si le texte est vide ou trop long, ou si la limite de notes ou de cles est atteinte. */
	public synchronized boolean ajouter(long user, long client, String texte) {
		if (texte == null || texte.isBlank() || texte.length() > LONGUEUR_MAX) {
			return false;
		}
		String cle = cle(user, client);
		List<Note> liste = notes.get(cle);
		if (liste == null) {
			if (notes.size() >= CLES_MAX) {
				return false;
			}
			liste = new ArrayList<>();
			notes.put(cle, liste);
		}
		if (liste.size() >= NOTES_PAR_CLE) {
			return false;
		}
		liste.add(new Note(++ordre, client, texte));
		return true;
	}

	/** Nombre total de notes de cet utilisateur, toutes societes clientes confondues. */
	public synchronized int total(long user) {
		return toutes(user).size();
	}

	/** Les {@code n} notes les plus recentes de cet utilisateur, toutes societes confondues, la plus recente d'abord. */
	public synchronized List<String> dernieres(long user, int n) {
		return toutes(user).stream().sorted(Comparator.comparingLong(Note::ordre).reversed()).limit(n).map(Note::texte)
			.toList();
	}

	private List<Note> toutes(long user) {
		String prefixe = user + ":";
		List<Note> resultat = new ArrayList<>();
		notes.forEach((c, l) -> {
			if (c.startsWith(prefixe)) {
				resultat.addAll(l);
			}
		});
		return resultat;
	}
}
