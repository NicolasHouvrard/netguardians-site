package com.logicielpourtous.agent;

import java.time.Clock;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Point d'entree de l'Agent de deploiement bleu-vert (Task 5+ du plan {@code
 * 2026-11-02-agent-deploiement-bleu-vert}) : processus Spring Boot INDEPENDANT (projet Maven
 * separe, voir {@code agent/pom.xml}) destine a tourner sur CHAQUE hote (y compris le Maitre),
 * pour piloter Docker/Nginx lors d'un changement de version.
 *
 * <p>{@code @EnableScheduling} : verification periodique de la version du Maitre
 * ({@link VerificationPeriodique}), qui passe par le meme verrou que le reveil HTTP
 * ({@link ReveilController#demanderCycle()}).
 */
@SpringBootApplication
@EnableScheduling
public class AgentApplication {

    public static void main(String[] args) {
        SpringApplication.run(AgentApplication.class, args);
    }

    /** Horloge de la pause apres echec ({@link GardeApresEchec}), remplacee dans les tests. */
    @Bean
    Clock horloge() {
        return Clock.systemDefaultZone();
    }
}
