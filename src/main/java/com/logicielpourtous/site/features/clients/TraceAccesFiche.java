package com.logicielpourtous.site.features.clients;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Trace des acces du PARTENAIRE aux fiches clients, dans le journal existant ({@link JournalAccesPartenaire}). Point
 * d'ecriture unique, appele par {@link FicheAcces} apres sa decision. L'action porte l'operation et la provenance
 * (ecran ou contrat SDK, donc plugin) ; elle ne porte jamais la cause d'un refus.
 *
 * <p>Politique d'echec, comme {@link AccesEspaceClientService} : un refus est journalise sans jamais pouvoir changer
 * le refus (un echec du journal est seulement signale dans les logs) ; un acces accorde n'est rendu que si sa trace
 * est ecrite, sinon le meme refus que les autres.</p>
 */
@Component
class TraceAccesFiche {

    /** Societe cliente non resolue (id nul, inconnue, ou fiche sans ligne de registre unique). */
    static final long SOCIETE_NON_RESOLUE = 0L;

    enum Operation {
        LECTURE, MODIFICATION
    }

    enum Provenance {
        ECRAN, PLUGIN
    }

    private static final Logger log = LoggerFactory.getLogger(TraceAccesFiche.class);

    private final JournalAccesPartenaire journal;

    TraceAccesFiche(JournalAccesPartenaire journal) {
        this.journal = journal;
    }

    /** Acces accorde : trace obligatoire. @throws AccesRefuseException si la trace n'a pas pu etre ecrite */
    void tracerAcces(Long userId, Long clientSocieteId, Operation operation, Provenance provenance) {
        try {
            journal.enregistrer(userId, societe(clientSocieteId), action("", operation, provenance));
        }
        catch (RuntimeException e) {
            log.error("Journal d'un acces a une fiche non ecrit, acces refuse : {}", e.getClass().getSimpleName());
            throw new AccesRefuseException();
        }
    }

    /** Acces refuse : trace au mieux, n'echoue jamais. */
    void tracerRefus(Long userId, Long clientSocieteId, Operation operation, Provenance provenance) {
        if (userId == null) {
            return;
        }
        try {
            journal.enregistrer(userId, societe(clientSocieteId), action("REFUS_", operation, provenance));
        }
        catch (RuntimeException e) {
            log.warn("Journal d'un refus d'acces a une fiche non ecrit : {}", e.getClass().getSimpleName());
        }
    }

    private static Long societe(Long clientSocieteId) {
        return clientSocieteId == null ? SOCIETE_NON_RESOLUE : clientSocieteId;
    }

    private static String action(String prefixe, Operation operation, Provenance provenance) {
        return prefixe + operation + "_FICHE_" + provenance;
    }
}
