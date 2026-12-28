package com.logicielpourtous.site.plugins.demandes;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

/** Dépôts factices EN MÉMOIRE des tests (aucune base) : ils implémentent les vraies interfaces et comptent les accès. */
final class DoublesDemandes {

	private DoublesDemandes() {
	}

	static void poserId(Object entite, long id) {
		try {
			Field f = entite.getClass().getDeclaredField("id");
			f.setAccessible(true);
			f.set(entite, id);
		}
		catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	static final class DemandesEnMemoire implements DemandeRepository {

		final List<Demande> lignes = new ArrayList<>();

		final AtomicInteger lectures = new AtomicInteger();

		final AtomicInteger ecritures = new AtomicInteger();

		private final AtomicLong ids = new AtomicLong(100);

		private final AtomicLong sequence = new AtomicLong(0);

		final AtomicInteger flushs = new AtomicInteger();

		/** Simule une modification concurrente : exécuté au prochain flush, qui échoue ensuite (verrou optimiste). */
		volatile Runnable conflitAuFlush;

		/** Dernier jeu de filtres de recherche reçu (vérification de la borne de pagination). */
		volatile Pageable dernierePage;

		@Override
		public synchronized <S extends Demande> S save(S demande) {
			ecritures.incrementAndGet();
			if (demande.getId() == null) {
				poserId(demande, ids.incrementAndGet());
				lignes.add(demande);
			}
			return demande;
		}

		private synchronized List<Demande> filtrer(Predicate<Demande> p) {
			lectures.incrementAndGet();
			return lignes.stream().filter(p).sorted(Comparator.comparing(Demande::getId).reversed()).toList();
		}

		private Page<Demande> page(List<Demande> l, Pageable pageable) {
			dernierePage = pageable;
			int de = (int) Math.min(pageable.getOffset(), l.size());
			int a = (int) Math.min(de + pageable.getPageSize(), l.size());
			return new PageImpl<>(l.subList(de, a), pageable, l.size());
		}

		@Override
		public void flush() {
			flushs.incrementAndGet();
			Runnable conflit = conflitAuFlush;
			if (conflit != null) {
				conflitAuFlush = null;
				conflit.run();
				throw new org.springframework.orm.ObjectOptimisticLockingFailureException(Demande.class, 0L);
			}
		}

		@Override
		public Optional<Demande> findByIdAndPartenaireSocieteId(Long id, Long partenaire) {
			return filtrer(d -> d.getId().equals(id) && d.getPartenaireSocieteId().equals(partenaire)).stream()
				.findFirst();
		}

		@Override
		public Optional<Demande> findByIdAndPartenaireSocieteIdAndClientSocieteId(Long id, Long partenaire,
				Long client) {
			return filtrer(d -> d.getId().equals(id) && d.getPartenaireSocieteId().equals(partenaire)
					&& client.equals(d.getClientSocieteId())).stream().findFirst();
		}

		@Override
		public Optional<Demande> findByReferenceAndPartenaireSocieteId(String reference, Long partenaire) {
			return filtrer(d -> d.getReference().equals(reference) && d.getPartenaireSocieteId().equals(partenaire))
				.stream().findFirst();
		}

		@Override
		public Page<Demande> findByPartenaireSocieteIdOrderByCreeLeDescIdDesc(Long partenaire, Pageable p) {
			return page(filtrer(d -> d.getPartenaireSocieteId().equals(partenaire)), p);
		}

		@Override
		public Page<Demande> findByPartenaireSocieteIdAndStatutOrderByCreeLeDescIdDesc(Long partenaire,
				StatutDemande statut, Pageable p) {
			return page(filtrer(d -> d.getPartenaireSocieteId().equals(partenaire) && d.getStatut() == statut), p);
		}

		@Override
		public Page<Demande> findByPartenaireSocieteIdAndClientSocieteIdOrderByCreeLeDescIdDesc(Long partenaire,
				Long client, Pageable p) {
			return page(filtrer(d -> d.getPartenaireSocieteId().equals(partenaire)
					&& client.equals(d.getClientSocieteId())), p);
		}

		@Override
		public Page<Demande> findByPartenaireSocieteIdAndAssigneUserIdOrderByCreeLeDescIdDesc(Long partenaire,
				Long assigne, Pageable p) {
			return page(filtrer(d -> d.getPartenaireSocieteId().equals(partenaire)
					&& assigne.equals(d.getAssigneUserId())), p);
		}

		@Override
		public Page<Demande> findByPartenaireSocieteIdAndCreeParUserIdOrderByCreeLeDescIdDesc(Long partenaire,
				Long creePar, Pageable p) {
			return page(filtrer(d -> d.getPartenaireSocieteId().equals(partenaire)
					&& creePar.equals(d.getCreeParUserId())), p);
		}

		@Override
		public Page<Demande> rechercherPourPartenaireSocieteId(Long partenaire, Collection<StatutDemande> statuts,
				long assigne, long client, String motif, Pageable p) {
			String re = enRegex(motif);
			return page(filtrer(d -> d.getPartenaireSocieteId().equals(partenaire) && statuts.contains(d.getStatut())
					&& (assigne == 0 || Long.valueOf(assigne).equals(d.getAssigneUserId()))
					&& (client == 0 || Long.valueOf(client).equals(d.getClientSocieteId()))
					&& (d.getTitre().toLowerCase().matches(re) || d.getReference().toLowerCase().matches(re))), p);
		}

		/** Interprète un motif LIKE avec « ! » comme caractère d'échappement (comme la requête réelle). */
		private static String enRegex(String motif) {
			StringBuilder sb = new StringBuilder("(?s)");
			for (int i = 0; i < motif.length(); i++) {
				char c = motif.charAt(i);
				if (c == '!' && i + 1 < motif.length()) {
					sb.append(java.util.regex.Pattern.quote(String.valueOf(motif.charAt(++i))));
				}
				else if (c == '%') {
					sb.append(".*");
				}
				else if (c == '_') {
					sb.append('.');
				}
				else {
					sb.append(java.util.regex.Pattern.quote(String.valueOf(c)));
				}
			}
			return sb.toString();
		}

		@Override
		public Page<Demande> aTraiterPourPartenaireSocieteId(Long partenaire, Collection<StatutDemande> statuts,
				long userId, Pageable p) {
			return page(filtrer(d -> d.getPartenaireSocieteId().equals(partenaire) && statuts.contains(d.getStatut())
					&& (d.getAssigneUserId() == null || d.getAssigneUserId() == userId)), p);
		}

		@Override
		public long countByPartenaireSocieteIdAndStatutIn(Long partenaire, Collection<StatutDemande> statuts) {
			return filtrer(d -> d.getPartenaireSocieteId().equals(partenaire) && statuts.contains(d.getStatut()))
				.size();
		}

		@Override
		public long countByPartenaireSocieteIdAndClientSocieteIdAndStatutIn(Long partenaire, Long client,
				Collection<StatutDemande> statuts) {
			return filtrer(d -> d.getPartenaireSocieteId().equals(partenaire) && client.equals(d.getClientSocieteId())
					&& statuts.contains(d.getStatut())).size();
		}

		@Override
		public long prochainNumeroReference() {
			return sequence.incrementAndGet();
		}

		/** Ajoute directement une demande (préparation d'un test), sans compter d'écriture. */
		synchronized Demande poser(long partenaire, Long client, String titre, StatutDemande statut) {
			Demande d = new Demande("D-2026-" + String.format("%06d", ids.get() + 1), partenaire, titre, "desc",
					CanalDemande.TELEPHONE);
			d.setClientSocieteId(client);
			d.setStatut(statut);
			poserId(d, ids.incrementAndGet());
			lignes.add(d);
			return d;
		}

	}

	static final class MessagesEnMemoire implements MessageRepository {

		final List<Message> lignes = new ArrayList<>();

		final AtomicInteger lecturesPubliques = new AtomicInteger();

		final AtomicInteger lecturesPartenaire = new AtomicInteger();

		final AtomicInteger ecritures = new AtomicInteger();

		private final AtomicLong ids = new AtomicLong(1000);

		@Override
		public synchronized <S extends Message> S save(S message) {
			ecritures.incrementAndGet();
			if (message.getId() == null) {
				poserId(message, ids.incrementAndGet());
				lignes.add(message);
			}
			return message;
		}

		@Override
		public synchronized List<Message> messagesPublicsDeLaDemande(Long demandeId) {
			lecturesPubliques.incrementAndGet();
			return lignes.stream()
				.filter(m -> m.getDemandeId().equals(demandeId) && m.getVisibilite() == VisibiliteMessage.PUBLIC)
				.toList();
		}

		@Override
		public synchronized List<Message> messagesDeLaDemandePourLePartenaire(Long demandeId) {
			lecturesPartenaire.incrementAndGet();
			return lignes.stream().filter(m -> m.getDemandeId().equals(demandeId)).toList();
		}

		@Override
		public synchronized long compterMessagesDeLaDemande(Long demandeId) {
			return lignes.stream().filter(m -> m.getDemandeId().equals(demandeId)).count();
		}

		@Override
		public synchronized long compterMessagesHorsJournal(Long demandeId) {
			return lignes.stream()
				.filter(m -> m.getDemandeId().equals(demandeId) && !Message.AUTEUR_SYSTEME.equals(m.getAuteurNom()))
				.count();
		}

		@Override
		public synchronized long compterJournalSature(Long demandeId) {
			return lignes.stream()
				.filter(m -> m.getDemandeId().equals(demandeId) && Message.AUTEUR_SYSTEME.equals(m.getAuteurNom())
						&& Message.JOURNAL_SATURE.equals(m.getContenu()))
				.count();
		}

		synchronized Message poserSysteme(long demandeId) {
			Message m = poser(demandeId, VisibiliteMessage.PRIVE, "journal");
			m.setAuteurNom(Message.AUTEUR_SYSTEME);
			return m;
		}

		synchronized Message poser(long demandeId, VisibiliteMessage v, String contenu) {
			Message m = new Message(demandeId, v, contenu);
			poserId(m, ids.incrementAndGet());
			lignes.add(m);
			return m;
		}

	}

}
