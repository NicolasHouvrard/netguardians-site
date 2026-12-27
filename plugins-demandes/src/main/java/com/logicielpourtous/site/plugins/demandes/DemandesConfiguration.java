package com.logicielpourtous.site.plugins.demandes;

import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.transaction.annotation.EnableTransactionManagement;

/**
 * Configuration du plugin « demandes » : scanne uniquement son propre paquet. L'EntityManagerFactory et le
 * gestionnaire de transactions sont fournis par la plateforme (contexte enfant du plugin).
 */
@Configuration
@ComponentScan("com.logicielpourtous.site.plugins.demandes")
@EnableJpaRepositories(basePackages = "com.logicielpourtous.site.plugins.demandes")
@EnableTransactionManagement
public class DemandesConfiguration {

}
