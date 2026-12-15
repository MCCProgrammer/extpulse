package com.mccprogrammer.extpulse.stats;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.IntStream;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.mccprogrammer.extpulse.catalog.CatalogService;
import com.mccprogrammer.extpulse.catalog.SearchTerms;
import com.mccprogrammer.extpulse.store.SearchHit;
import com.mccprogrammer.extpulse.store.Store;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Where an extension comes up for the search terms its owner follows: today, against a
 * week before, at best this month, and who comes first.
 */
@Service
class SearchPositions {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final JdbcClient jdbc;

	private final CatalogService catalog;

	private final Clock clock;

	SearchPositions(JdbcClient jdbc, CatalogService catalog, Clock clock) {
		this.jdbc = jdbc;
		this.catalog = catalog;
		this.clock = clock;
	}

	/** One position per followed term, by store and term. */
	List<Position> of(long userId, long extensionId) {
		this.catalog.requireOwnedExtension(userId, extensionId);
		LocalDate today = LocalDate.now(this.clock);
		List<Row> rows = this.jdbc.sql("""
				SELECT t.id AS term_id, t.store, t.term,
				       latest.taken_on, latest.position, latest.results, latest.top::text AS top,
				       week.taken_on AS week_taken_on, week.position AS week_position,
				       (SELECT min(position) FROM search_ranks r WHERE r.search_term_id = t.id
				        AND r.taken_on > :monthBefore AND r.taken_on <= :today) AS best_this_month
				FROM search_terms t
				LEFT JOIN LATERAL (SELECT taken_on, position, results, top FROM search_ranks r
				                   WHERE r.search_term_id = t.id AND r.taken_on <= :today
				                   ORDER BY taken_on DESC LIMIT 1) latest ON true
				LEFT JOIN LATERAL (SELECT taken_on, position FROM search_ranks r
				                   WHERE r.search_term_id = t.id AND r.taken_on <= :weekBefore
				                   ORDER BY taken_on DESC LIMIT 1) week ON true
				WHERE t.extension_id = :extension
				ORDER BY t.store, lower(t.term), t.id
				""")
			.param("extension", extensionId)
			.param("today", today)
			.param("weekBefore", today.minusDays(7))
			.param("monthBefore", today.minusDays(30))
			.query(Row.class)
			.list();
		Set<String> own = keys("SELECT store, external_id FROM listings WHERE extension_id = :extension", extensionId);
		Set<String> competitors = keys("SELECT store, external_id FROM competitors WHERE extension_id = :extension",
				extensionId);
		return rows.stream().map((row) -> row.position(own, competitors)).toList();
	}

	/** The stores this extension is on whose search can be followed. */
	List<Store> stores(long extensionId) {
		return this.jdbc.sql("SELECT DISTINCT store FROM listings WHERE extension_id = :extension")
			.param("extension", extensionId)
			.query(Store.class)
			.list()
			.stream()
			.filter(SearchTerms::searchable)
			.sorted()
			.toList();
	}

	private Set<String> keys(String sql, long extensionId) {
		return new HashSet<>(this.jdbc.sql(sql)
			.param("extension", extensionId)
			.query((rs, n) -> key(Store.valueOf(rs.getString("store")), rs.getString("external_id")))
			.list());
	}

	private static String key(Store store, String externalId) {
		return store.name() + ":" + externalId.toLowerCase(Locale.ROOT);
	}

	/**
	 * Where the extension came for one term.
	 *
	 * @param takenOn the latest search, or {@code null} before the first
	 * @param position its place in that search, or {@code null} when it wasn't in the
	 * first 100
	 * @param results how many listings matched
	 * @param weekTakenOn the search 7 or more days before, or {@code null} without one
	 * @param bestThisMonth its best place in the last 30 days, or {@code null}
	 * @param top the first 10 results
	 */
	record Position(long termId, Store store, String term, LocalDate takenOn, Integer position, Long results,
			LocalDate weekTakenOn, Integer weekPosition, Integer bestThisMonth, List<Hit> top) {

		/** Places gained since a week before (negative: lost), when both are known. */
		@JsonProperty
		public Integer change() {
			return (this.position != null && this.weekPosition != null) ? this.weekPosition - this.position : null;
		}

		/** "▲ 3", "▼ 2", "Same", "▲ into the first 100"; {@code null} without a week. */
		@JsonProperty
		public String movement() {
			if (this.takenOn == null || this.weekTakenOn == null) {
				return null;
			}
			if (this.position == null) {
				return (this.weekPosition == null) ? "Same" : "▼ out of the first 100";
			}
			if (this.weekPosition == null) {
				return "▲ into the first 100";
			}
			int change = change();
			return (change > 0) ? "▲ " + change : (change < 0) ? "▼ " + (-change) : "Same";
		}

		/** up, down or same, for the movement's colour. */
		public String trend() {
			String movement = movement();
			return (movement == null) ? null
					: movement.startsWith("▲") ? "up" : movement.startsWith("▼") ? "down" : "same";
		}

	}

	/**
	 * A listing among the first results.
	 *
	 * @param you whether it is the extension itself
	 * @param competitor whether it is one of its competitors
	 */
	record Hit(int position, String externalId, String displayName, String publisher, long installs, boolean you,
			boolean competitor) {
	}

	record Row(long termId, Store store, String term, LocalDate takenOn, Integer position, Long results, String top,
			LocalDate weekTakenOn, Integer weekPosition, Integer bestThisMonth) {

		Position position(Set<String> own, Set<String> competitors) {
			List<SearchHit> hits = (this.top == null) ? List.of()
					: Arrays.asList(JSON.readValue(this.top, SearchHit[].class));
			List<Hit> top = IntStream.range(0, hits.size()).mapToObj((i) -> {
				SearchHit hit = hits.get(i);
				String key = key(this.store, hit.externalId());
				return new Hit(i + 1, hit.externalId(), hit.displayName(), hit.publisher(), hit.installs(),
						own.contains(key), competitors.contains(key));
			}).toList();
			return new Position(this.termId, this.store, this.term, this.takenOn, this.position, this.results,
					this.weekTakenOn, this.weekPosition, this.bestThisMonth, top);
		}

	}

}
