package com.logicielpourtous.site.features.plateforme;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.Part;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URLDecoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Borne le corps des POST de la passerelle publique {@code /pub/} à {@code app.plateforme.widget-public.taille-max}
 * octets (16 Ko par défaut), que la requête annonce un {@code Content-Length} ou non (corps en morceaux, longueur
 * absente ou mensongère).
 * <p>
 * Le corps est lu ici, une seule fois, dans une mémoire elle-même bornée à la taille maximale plus un octet : jamais
 * davantage, même pour un envoi de plusieurs gigaoctets. Au-delà, ou si la longueur annoncée dépasse déjà la borne,
 * le corps n'est pas lu du tout (il n'est ni conservé ni analysé) : la requête est marquée
 * ({@link #ATTRIBUT_DEPASSE}) et {@link ProtectionWidgetPublic} répond {@code taille} sans appeler le plugin. Sinon la
 * requête est rejouée au plugin par un enveloppeur dont les paramètres de formulaire sont lus ici, depuis ces octets
 * seulement (jamais par l'analyse non bornée du conteneur). Les envois {@code multipart} ne sont pas pris en charge sur
 * {@code /pub} : leurs parties sont vides, donc sans jeton, donc refusés.
 */
@Component
@org.springframework.core.annotation.Order(FiltreCorpsPublic.ORDRE)
@ConditionalOnProperty(name = "app.plateforme.actif", havingValue = "true")
public class FiltreCorpsPublic extends OncePerRequestFilter {

	/**
	 * Ordre du filtre : AVANT la chaîne de sécurité (ordre -100), donc avant tout code qui lirait les paramètres d'un
	 * POST {@code /pub} (la lecture d'un paramètre consomme le corps, sans borne, côté conteneur). Vérifié : aucun
	 * filtre du cœur ne lit de paramètre sur {@code /pub} (le filtre de captcha ne vise que {@code /login},
	 * {@code /register}, {@code /reset-password} ; le CSRF de session exclut {@code /pub}).
	 */
	static final int ORDRE = -200;

	/** Attribut de requête : le corps dépasse la borne. */
	static final String ATTRIBUT_DEPASSE = FiltreCorpsPublic.class.getName() + ".depasse";

	private final long tailleMax;

	public FiltreCorpsPublic(@Value("${app.plateforme.widget-public.taille-max:16384}") long tailleMax) {
		this.tailleMax = tailleMax;
	}

	@Override
	protected boolean shouldNotFilter(HttpServletRequest requete) {
		return !"POST".equals(requete.getMethod())
				|| !requete.getRequestURI().startsWith(requete.getContextPath() + RoutagePlugins.PREFIXE_PUB);
	}

	@Override
	protected void doFilterInternal(HttpServletRequest requete, HttpServletResponse reponse, FilterChain chaine)
			throws ServletException, IOException {
		byte[] corps = new byte[0];
		boolean depasse = longueurDeclaree(requete) > tailleMax;
		if (!depasse) {
			corps = requete.getInputStream().readNBytes((int) Math.min(tailleMax + 1, Integer.MAX_VALUE - 8));
			if (corps.length > tailleMax) {
				depasse = true;
				corps = new byte[0];
			}
		}
		requete.setAttribute(ATTRIBUT_DEPASSE, depasse);
		chaine.doFilter(new RequeteBornee(requete, corps), reponse);
	}

	/** Longueur annoncée par {@code Content-Length}, ou -1 si absente ou illisible. */
	static long longueurDeclaree(HttpServletRequest requete) {
		String valeur = requete.getHeader("Content-Length");
		if (valeur != null) {
			try {
				return Long.parseLong(valeur.trim());
			}
			catch (NumberFormatException e) {
				return -1;
			}
		}
		return requete.getContentLengthLong();
	}

	/** Requête rejouée depuis des octets déjà lus ; les paramètres viennent de la chaîne de requête et de ces octets. */
	static final class RequeteBornee extends HttpServletRequestWrapper {

		private final byte[] corps;

		private Map<String, String[]> parametres;

		RequeteBornee(HttpServletRequest requete, byte[] corps) {
			super(requete);
			this.corps = corps;
		}

		private Charset jeu() {
			String nom = getCharacterEncoding();
			try {
				return nom == null ? StandardCharsets.UTF_8 : Charset.forName(nom);
			}
			catch (RuntimeException e) {
				return StandardCharsets.UTF_8;
			}
		}

		@Override
		public ServletInputStream getInputStream() {
			ByteArrayInputStream flux = new ByteArrayInputStream(corps);
			return new ServletInputStream() {
				@Override
				public int read() {
					return flux.read();
				}

				@Override
				public int read(byte[] b, int off, int len) {
					return flux.read(b, off, len);
				}

				@Override
				public boolean isFinished() {
					return flux.available() == 0;
				}

				@Override
				public boolean isReady() {
					return true;
				}

				@Override
				public void setReadListener(ReadListener lecteur) {
					throw new IllegalStateException("Lecture asynchrone non prise en charge sur /pub");
				}
			};
		}

		@Override
		public BufferedReader getReader() {
			return new BufferedReader(new InputStreamReader(new ByteArrayInputStream(corps), jeu()));
		}

		@Override
		public Collection<Part> getParts() {
			return List.of();
		}

		@Override
		public Part getPart(String nom) {
			return null;
		}

		private synchronized Map<String, String[]> parametres() {
			if (parametres == null) {
				Map<String, List<String>> lus = new LinkedHashMap<>();
				ajouter(lus, getQueryString(), StandardCharsets.UTF_8);
				String type = getContentType();
				if (type != null && type.toLowerCase(Locale.ROOT).startsWith("application/x-www-form-urlencoded")) {
					ajouter(lus, new String(corps, jeu()), jeu());
				}
				Map<String, String[]> resultat = new LinkedHashMap<>();
				lus.forEach((k, v) -> resultat.put(k, v.toArray(String[]::new)));
				parametres = Collections.unmodifiableMap(resultat);
			}
			return parametres;
		}

		private static void ajouter(Map<String, List<String>> lus, String texte, Charset jeu) {
			if (texte == null || texte.isEmpty()) {
				return;
			}
			for (String paire : texte.split("&")) {
				if (paire.isEmpty()) {
					continue;
				}
				int egal = paire.indexOf('=');
				try {
					String cle = URLDecoder.decode(egal < 0 ? paire : paire.substring(0, egal), jeu);
					String valeur = egal < 0 ? "" : URLDecoder.decode(paire.substring(egal + 1), jeu);
					lus.computeIfAbsent(cle, k -> new java.util.ArrayList<>()).add(valeur);
				}
				catch (IllegalArgumentException e) {
					// Paire mal encodée : ignorée (jamais une erreur côté serveur).
				}
			}
		}

		@Override
		public String getParameter(String nom) {
			String[] v = parametres().get(nom);
			return v == null || v.length == 0 ? null : v[0];
		}

		@Override
		public String[] getParameterValues(String nom) {
			String[] v = parametres().get(nom);
			return v == null ? null : v.clone();
		}

		@Override
		public Enumeration<String> getParameterNames() {
			return Collections.enumeration(parametres().keySet());
		}

		@Override
		public Map<String, String[]> getParameterMap() {
			return parametres();
		}

	}

}
