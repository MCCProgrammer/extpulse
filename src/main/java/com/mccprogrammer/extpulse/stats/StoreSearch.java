package com.mccprogrammer.extpulse.stats;

import java.time.Duration;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.mccprogrammer.extpulse.ApiProblem;
import com.mccprogrammer.extpulse.catalog.SearchTerms;
import com.mccprogrammer.extpulse.store.SearchHit;
import com.mccprogrammer.extpulse.store.SearchResults;
import com.mccprogrammer.extpulse.store.Store;
import com.mccprogrammer.extpulse.store.StoreException;
import com.mccprogrammer.extpulse.store.StoreSource;
import io.github.resilience4j.ratelimiter.RateLimiter;
import io.github.resilience4j.ratelimiter.RateLimiterConfig;
import io.github.resilience4j.ratelimiter.RequestNotPermitted;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * A store's search right now, for any words: the first 100 results in the store's order,
 * with the user's own extensions marked and where each of them comes. Nothing is kept;
 * following a term does that.
 */
@Service
class StoreSearch {

	private static final Logger logger = LoggerFactory.getLogger(StoreSearch.class);

	/** Searches each store may get from everyone together, per minute. */
	static final int PER_MINUTE = 20;

	private final JdbcClient jdbc;

	private final Map<Store, StoreSource> sources = new EnumMap<>(Store.class);

	private final Map<Store, RateLimiter> paces = new EnumMap<>(Store.class);

	StoreSearch(JdbcClient jdbc, List<StoreSource> sources) {
		this.jdbc = jdbc;
		sources.forEach((source) -> this.sources.put(source.store(), source));
		RateLimiterConfig pace = RateLimiterConfig.custom()
			.limitForPeriod(PER_MINUTE)
			.limitRefreshPeriod(Duration.ofMinutes(1))
			.timeoutDuration(Duration.ZERO)
			.build();
		for (Store store : Store.values()) {
			this.paces.put(store, RateLimiter.of("search-" + store.name(), pace));
		}
	}

	/**
	 * Searches the store for the words, as its users would.
	 * @throws org.springframework.web.ErrorResponseException 400 for a store whose search
	 * can't be read or words that are blank or too long, 429 when the store has had
	 * enough searches this minute, 502 when it can't be read
	 */
	Search search(long userId, Store store, String words) {
		String term = SearchTerms.normalize(words);
		if (!SearchTerms.searchable(store)) {
			throw ApiProblem.of(HttpStatus.BAD_REQUEST, store.displayName() + "'s search can't be read");
		}
		if (term.isEmpty() || term.length() > SearchTerms.MAX_LENGTH) {
			throw ApiProblem.of(HttpStatus.BAD_REQUEST, "Search for 1 to " + SearchTerms.MAX_LENGTH + " characters");
		}
		SearchResults results;
		try {
			results = RateLimiter.decorateSupplier(this.paces.get(store), () -> this.sources.get(store).search(term))
				.get()
				.orElseThrow();
		}
		catch (RequestNotPermitted ex) {
			throw ApiProblem.of(HttpStatus.TOO_MANY_REQUESTS, "Too many searches right now; try again in a minute", ex);
		}
		catch (StoreException ex) {
			logger.warn("Searching {} on {} failed", term, store, ex);
			throw ApiProblem.of(HttpStatus.BAD_GATEWAY, store.displayName() + " could not be read; try again later.",
					ex);
		}
		List<Yours> listings = yours(userId, store, term);
		Map<String, Yours> byId = new HashMap<>();
		listings.forEach((listing) -> byId.put(listing.externalId().toLowerCase(Locale.ROOT), listing));
		List<SearchHit> hits = results.hits();
		List<Result> rows = IntStream.range(0, hits.size()).mapToObj((i) -> {
			SearchHit hit = hits.get(i);
			Yours own = byId.get(hit.externalId().toLowerCase(Locale.ROOT));
			return new Result(i + 1, hit.externalId(), hit.displayName(), hit.publisher(), hit.installs(),
					(own != null) ? own.extensionId() : null);
		}).toList();
		List<Yours> placed = listings.stream()
			.map((listing) -> listing.at(results.positionOf(listing.externalId())))
			.toList();
		return new Search(store, term, Math.max(results.total(), hits.size()), placed, rows);
	}

	/** The user's listings on the store, and whether each follows the term already. */
	private List<Yours> yours(long userId, Store store, String term) {
		Set<Long> following = new HashSet<>(this.jdbc.sql("""
				SELECT t.extension_id FROM search_terms t
				JOIN extensions e ON e.id = t.extension_id
				JOIN publishers p ON p.id = e.publisher_id
				WHERE p.user_id = :user AND t.store = :store AND lower(t.term) = lower(:term)""")
			.param("user", userId)
			.param("store", store.name())
			.param("term", term)
			.query(Long.class)
			.list());
		return this.jdbc.sql("""
				SELECT e.id AS extension_id, e.display_name, l.external_id FROM listings l
				JOIN extensions e ON e.id = l.extension_id
				JOIN publishers p ON p.id = e.publisher_id
				WHERE p.user_id = :user AND l.store = :store
				ORDER BY e.display_name, e.id""")
			.param("user", userId)
			.param("store", store.name())
			.query((rs, n) -> new Yours(rs.getLong("extension_id"), rs.getString("display_name"),
					rs.getString("external_id"), null, following.contains(rs.getLong("extension_id"))))
			.list();
	}

	/**
	 * One search.
	 *
	 * @param total how many listings match, as the store counts them
	 * @param yours each of your extensions on the store, with its place
	 * @param results the first 100, in the store's order
	 */
	record Search(Store store, String term, long total, List<Yours> yours, List<Result> results) {
	}

	/**
	 * A listing in the results.
	 *
	 * @param extensionId yours, when it is one of your extensions; {@code null} otherwise
	 */
	record Result(int position, String externalId, String displayName, String publisher, long installs,
			Long extensionId) {

		@JsonProperty
		public boolean you() {
			return this.extensionId != null;
		}

	}

	/**
	 * One of your extensions on the store.
	 *
	 * @param position its place, or {@code null} when it isn't in the first 100
	 * @param followed whether it follows this term already
	 */
	record Yours(long extensionId, String displayName, String externalId, Integer position, boolean followed) {

		Yours at(Integer position) {
			return new Yours(this.extensionId, this.displayName, this.externalId, position, this.followed);
		}

	}

}
