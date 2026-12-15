package com.mccprogrammer.extpulse.stats;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import com.mccprogrammer.extpulse.catalog.CatalogService;
import com.mccprogrammer.extpulse.store.Store;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Where an extension stands among its competitors, store by store: its listing and theirs
 * by installs, with what each gained in the last 7 and 30 days.
 */
@Service
class Standings {

	private final JdbcClient jdbc;

	private final CatalogService catalog;

	private final Clock clock;

	Standings(JdbcClient jdbc, CatalogService catalog, Clock clock) {
		this.jdbc = jdbc;
		this.catalog = catalog;
		this.clock = clock;
	}

	/** One standing per store that has competitors, in store order. */
	List<Standing> of(long userId, long extensionId) {
		this.catalog.requireOwnedExtension(userId, extensionId);
		LocalDate today = LocalDate.now(this.clock);
		List<Row> competitors = this.jdbc.sql("""
				SELECT c.id AS competitor_id, c.store, c.display_name AS name, c.publisher, c.url,
				       latest.installs, latest.rating_avg, latest.rating_count,
				       (SELECT installs FROM competitor_snapshots s WHERE s.competitor_id = c.id
				        AND s.taken_on <= :weekBefore ORDER BY taken_on DESC LIMIT 1) AS installs_week_before,
				       (SELECT installs FROM competitor_snapshots s WHERE s.competitor_id = c.id
				        AND s.taken_on <= :monthBefore ORDER BY taken_on DESC LIMIT 1) AS installs_month_before
				FROM competitors c
				LEFT JOIN LATERAL (SELECT installs, rating_avg, rating_count FROM competitor_snapshots s
				                   WHERE s.competitor_id = c.id AND s.taken_on <= :today
				                   ORDER BY taken_on DESC LIMIT 1) latest ON true
				WHERE c.extension_id = :extension
				""")
			.param("extension", extensionId)
			.param("today", today)
			.param("weekBefore", today.minusDays(7))
			.param("monthBefore", today.minusDays(30))
			.query(Row.class)
			.list();
		if (competitors.isEmpty()) {
			return List.of();
		}
		List<Row> own = this.jdbc.sql("""
				SELECT NULL::bigint AS competitor_id, l.store, e.display_name AS name, p.name AS publisher, l.url,
				       latest.installs, latest.rating_avg, latest.rating_count,
				       (SELECT installs FROM snapshots s WHERE s.listing_id = l.id
				        AND s.taken_on <= :weekBefore ORDER BY taken_on DESC LIMIT 1) AS installs_week_before,
				       (SELECT installs FROM snapshots s WHERE s.listing_id = l.id
				        AND s.taken_on <= :monthBefore ORDER BY taken_on DESC LIMIT 1) AS installs_month_before
				FROM listings l
				JOIN extensions e ON e.id = l.extension_id
				JOIN publishers p ON p.id = e.publisher_id
				LEFT JOIN LATERAL (SELECT installs, rating_avg, rating_count FROM snapshots s
				                   WHERE s.listing_id = l.id AND s.taken_on <= :today
				                   ORDER BY taken_on DESC LIMIT 1) latest ON true
				WHERE l.extension_id = :extension
				""")
			.param("extension", extensionId)
			.param("today", today)
			.param("weekBefore", today.minusDays(7))
			.param("monthBefore", today.minusDays(30))
			.query(Row.class)
			.list();
		Map<Store, List<Entry>> byStore = new EnumMap<>(Store.class);
		competitors
			.forEach((row) -> byStore.computeIfAbsent(row.store(), (store) -> new ArrayList<>()).add(row.entry()));
		own.stream()
			.filter((row) -> byStore.containsKey(row.store()))
			.forEach((row) -> byStore.get(row.store()).add(row.entry()));
		return byStore.entrySet().stream().map((store) -> Standing.of(store.getKey(), store.getValue())).toList();
	}

	/**
	 * One store's listings, the most installs first.
	 *
	 * @param installsRank your place by installs, or {@code null} without your numbers
	 * there
	 * @param growthRank your place by installs gained in the last 7 days, among those
	 * with 7 days of numbers; {@code null} until you have them
	 */
	record Standing(Store store, List<Entry> entries, Integer installsRank, Integer growthRank, int growthCount) {

		static Standing of(Store store, List<Entry> entries) {
			List<Entry> byInstalls = entries.stream()
				.sorted(Comparator.comparing(Entry::installs, Comparator.nullsLast(Comparator.reverseOrder()))
					.thenComparing(Entry::name))
				.toList();
			List<Entry> byGrowth = entries.stream()
				.filter((entry) -> entry.weekGain() != null)
				.sorted(Comparator.comparing(Entry::weekGain).reversed())
				.toList();
			return new Standing(store, byInstalls, rankOfYou(byInstalls, true), rankOfYou(byGrowth, false),
					byGrowth.size());
		}

		private static Integer rankOfYou(List<Entry> ranked, boolean needsInstalls) {
			for (int i = 0; i < ranked.size(); i++) {
				Entry entry = ranked.get(i);
				if (entry.you()) {
					return (needsInstalls && entry.installs() == null) ? null : i + 1;
				}
			}
			return null;
		}

		/**
		 * "#2 of 5 by installs · #1 of 4 by installs gained in the last 7 days", or what
		 * of it is known.
		 */
		public String summary() {
			List<String> parts = new ArrayList<>();
			if (this.installsRank != null) {
				parts.add("#" + this.installsRank + " of " + this.entries.size() + " by installs");
			}
			if (this.growthRank != null) {
				parts.add("#" + this.growthRank + " of " + this.growthCount + " by installs gained in the last 7 days");
			}
			return parts.isEmpty() ? "You have no numbers on this store yet" : String.join(" · ", parts);
		}

	}

	/**
	 * A listing in a standing: yours ({@code you}, without a {@code competitorId}) or a
	 * competitor's.
	 *
	 * @param weekGain installs gained in the last 7 days, or {@code null} without numbers
	 * that old
	 */
	record Entry(Long competitorId, boolean you, String name, String publisher, String url, Long installs,
			Long weekGain, Long monthGain, BigDecimal ratingAvg, Integer ratingCount) {
	}

	record Row(Long competitorId, Store store, String name, String publisher, String url, Long installs,
			BigDecimal ratingAvg, Integer ratingCount, Long installsWeekBefore, Long installsMonthBefore) {

		Entry entry() {
			return new Entry(this.competitorId, this.competitorId == null, this.name, this.publisher, this.url,
					this.installs, difference(this.installs, this.installsWeekBefore),
					difference(this.installs, this.installsMonthBefore), this.ratingAvg, this.ratingCount);
		}

		private static Long difference(Long now, Long before) {
			return (now != null && before != null) ? now - before : null;
		}

	}

}
