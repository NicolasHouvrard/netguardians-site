package com.logicielpourtous.site.support;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Properties;

import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * Connexion a la base PostgreSQL de test pour les tests qui n'ont pas de contexte Spring (plateforme de plugins).
 *
 * <p>Meme source que l'application : chaque propriete {@code spring.datasource.*} est prise, dans cet ordre, dans les
 * proprietes systeme de la JVM, puis dans la variable d'environnement correspondante ({@code SPRING_DATASOURCE_URL},
 * {@code SPRING_DATASOURCE_USERNAME}, {@code SPRING_DATASOURCE_PASSWORD}, comme les fournit l'integration continue),
 * enfin dans {@code src/main/resources/application-local.properties}. Rien n'est jamais journalise.
 */
public record BaseDeDonneesDeTest(String url, String utilisateur, String motDePasse) {

    private static final Path FICHIER_LOCAL = Path.of("src/main/resources/application-local.properties");

    /** Identifiants de la base de test, resolus comme le ferait l'application. */
    public static BaseDeDonneesDeTest courante() {
        Properties fichier = new Properties();
        if (Files.isRegularFile(FICHIER_LOCAL)) {
            try (InputStream in = Files.newInputStream(FICHIER_LOCAL)) {
                fichier.load(in);
            }
            catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return new BaseDeDonneesDeTest(propriete(fichier, "spring.datasource.url"),
                propriete(fichier, "spring.datasource.username"), propriete(fichier, "spring.datasource.password"));
    }

    /** Source de donnees simple (une connexion par appel), suffisante pour les tests. */
    public DriverManagerDataSource source() {
        return new DriverManagerDataSource(url, utilisateur, motDePasse);
    }

    private static String propriete(Properties fichier, String cle) {
        String valeur = System.getProperty(cle);
        if (valeur == null) {
            valeur = System.getenv(cle.toUpperCase(Locale.ROOT).replace('.', '_').replace("-", ""));
        }
        if (valeur == null) {
            valeur = fichier.getProperty(cle);
        }
        return valeur;
    }

    /** Jamais le mot de passe dans un message. */
    @Override
    public String toString() {
        return "BaseDeDonneesDeTest[" + url + ", " + utilisateur + "]";
    }
}
