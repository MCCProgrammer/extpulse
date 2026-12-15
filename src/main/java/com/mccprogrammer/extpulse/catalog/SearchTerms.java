package com.mccprogrammer.extpulse.catalog;

import java.time.Clock;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.mccprogrammer.extpulse.ApiProblem;
import com.mccprogrammer.extpulse.store.SearchResults;
import com.mccprogrammer.extpulse.store.Store;
import com.mccprogrammer.extpulse.store.StoreException;
import com.mccprogrammer.extpulse.store.StoreSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * The search terms users follow and where their extension came up for each, day by day. A
 * new term is searched at once, so its position shows straight away.
 */
@Service
public class SearchTerms {

	private static final Logger logger = LoggerFactory.getLogger(SearchTerms.class);

	/** A handful of the words people would type; the store's own search does the rest. */
	static final int MAX_PER_EXTENSION = 10;

	public static final int MAX_LENGTH = 100;

	/** The results kept each day, to show who comes first. */
	static final int TOP = 10;

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final String SELECT = """
			SELECT t.id, t.extension_id, t.store, t.term, l.external_id FROM search_terms t
			LEFT JOIN LATERAL (SELECT external_id FROM listings l
			                   WHERE l.extension_id = t.extension_id AND l.store = t.store
			                   ORDER BY l.id LIMIT 1) l ON true
			""";

	private final JdbcClient jdbc;

	private final CatalogService catalog;

	private final Map<Store, StoreSource> sources = new EnumMap<>(Store.class);

	private final Clock clock;

	SearchTerms(JdbcClient jdbc, CatalogService catalog, List<StoreSource> sources, Clock clock) {
		this.jdbc = jdbc;
		this.catalog = catalog;
		this.clock = clock;
		sources.forEach((source) -> this.sources.put(source.store(), source));
	}

	/** Whether the store's search can be followed. */
	public static boolean searchable(Store store) {
		return store != Store.CHROME_WEB_STORE;
	}

	/**
	 * Follows a search term for one of the user's extensions, on a store the extension is
	 * on, and searches it once. A store that can't be reached now leaves the term without
	 * a position until the next collection.
	 */
	public SearchTerm add(long userId, long extensionId, Store store, String term) {
		this.catalog.requireOwnedExtension(userId, extensionId);
		String words = normalize(term);
		if (!searchable(store)) {
			throw ApiProblem.of(HttpStatus.BAD_REQUEST, store.displayName() + "'s search can't be followed");
		}
		if (words.isEmpty() || words.length() > MAX_LENGTH) {
			throw ApiProblem.of(HttpStatus.BAD_REQUEST, "A search term has 1 to " + MAX_LENGTH + " characters");
		}
		if (!onStore(extensionId, store)) {
			throw ApiProblem.of(HttpStatus.BAD_REQUEST, "This extension isn't on " + store.displayName());
		}
		if (of(extensionId).size() >= MAX_PER_EXTENSION) {
			throw ApiProblem.of(HttpStatus.CONFLICT,
					"An extension can have up to " + MAX_PER_EXTENSION + " search terms; remove one first");
		}
		long id;
		try {
			id = this.jdbc.sql("""
					INSERT INTO search_terms (extension_id, store, term) VALUES (:extension, :store, :term)
					RETURNING id""")
				.param("extension", extensionId)
				.param("store", store.name())
				.param("term", words)
				.query(Long.class)
				.single();
		}
		catch (DuplicateKeyException ex) {
			throw ApiProblem.of(HttpStatus.CONFLICT, "\"" + words + "\" is already followed on " + store.displayName(),
					ex);
		}
		SearchTerm added = find(id).orElseThrow();
		try {
			this.sources.get(store)
				.search(words)
				.ifPresent((results) -> saveRank(added, LocalDate.now(this.clock), results));
		}
		catch (StoreException ex) {
			logger.warn("Searching {} on {} failed; the collection tries again", words, store, ex);
		}
		return added;
	}

	/** Stops following a term; its positions go with it. */
	public void remove(long userId, long termId) {
		int removed = this.jdbc.sql("""
				DELETE FROM search_terms t USING extensions e, publishers p
				WHERE t.id = :id AND e.id = t.extension_id AND p.id = e.publisher_id AND p.user_id = :user""")
			.param("id", termId)
			.param("user", userId)
			.update();
		if (removed == 0) {
			throw ApiProblem.of(HttpStatus.NOT_FOUND, "You have no search term " + termId);
		}
	}

	/** The terms of one extension, by store and term. */
	public List<SearchTerm> of(long extensionId) {
		return this.jdbc.sql(SELECT + "WHERE t.extension_id = :extension ORDER BY t.store, lower(t.term), t.id")
			.param("extension", extensionId)
			.query(SearchTerm.class)
			.list();
	}

	/** Every term of every user, for the daily collection. */
	public List<SearchTerm> all() {
		return this.jdbc.sql(SELECT + "ORDER BY t.id").query(SearchTerm.class).list();
	}

	/**
	 * Where the term's extension came in the results, with the first {@link #TOP}; a
	 * second write on the same day replaces the first.
	 */
	public void saveRank(SearchTerm term, LocalDate takenOn, SearchResults results) {
		Integer position = (term.externalId() != null) ? results.positionOf(term.externalId()) : null;
		this.jdbc.sql("""
				INSERT INTO search_ranks (search_term_id, taken_on, position, results, top)
				VALUES (:term, :takenOn, :position, :results, CAST(:top AS jsonb))
				ON CONFLICT (search_term_id, taken_on) DO UPDATE SET
				    position = EXCLUDED.position,
				    results = EXCLUDED.results,
				    top = EXCLUDED.top,
				    collected_at = now()
				""")
			.param("term", term.id())
			.param("takenOn", takenOn)
			.param("position", position, java.sql.Types.INTEGER)
			.param("results", Math.max(results.total(), results.hits().size()))
			.param("top", JSON.writeValueAsString(results.hits().stream().limit(TOP).toList()))
			.update();
	}

	private Optional<SearchTerm> find(long id) {
		return this.jdbc.sql(SELECT + "WHERE t.id = :id").param("id", id).query(SearchTerm.class).optional();
	}

	private boolean onStore(long extensionId, Store store) {
		return this.jdbc.sql("SELECT count(*) > 0 FROM listings WHERE extension_id = :extension AND store = :store")
			.param("extension", extensionId)
			.param("store", store.name())
			.query(Boolean.class)
			.single();
	}

	// The stores treat runs of spaces as one; so does the term.
	public static String normalize(String term) {
		return (term == null) ? "" : term.strip().replaceAll("\\s+", " ");
	}

}
