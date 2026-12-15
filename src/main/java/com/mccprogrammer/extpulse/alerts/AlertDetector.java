package com.mccprogrammer.extpulse.alerts;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

import com.mccprogrammer.extpulse.alerts.SummaryReport.BestDay;
import com.mccprogrammer.extpulse.alerts.SummaryReport.NewReview;
import com.mccprogrammer.extpulse.store.Store;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Finds what each rule should alert about, in SQL, and words it. Every detection carries
 * a key naming what it is about (this review, this version, this day's spike), so finding
 * it again later adds nothing: the outbox keeps one alert per rule and key.
 */
@Component
class AlertDetector {

	// The listings each rule watches: those of the rule's user.
	private static final String RULE_LISTINGS = """
			FROM alert_rules ar
			JOIN publishers p ON p.user_id = ar.user_id
			JOIN extensions e ON e.publisher_id = p.id
			JOIN listings l ON l.extension_id = e.id
			""";

	private static final DateTimeFormatter DAY_MONTH = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);

	private final JdbcClient jdbc;

	private final SummaryMail mail;

	AlertDetector(JdbcClient jdbc, SummaryMail mail) {
		this.jdbc = jdbc;
		this.mail = mail;
	}

	/**
	 * Reviews first seen since {@code since} with few stars. Reviews written before the
	 * listing was tracked are history, not news, and don't alert.
	 */
	List<Detection> lowRatings(Instant since) {
		return this.jdbc.sql("""
				SELECT ar.id AS rule_id, r.id AS review_id, e.display_name, l.store, r.rating, r.text, r.author,
				       r.product_version
				""" + RULE_LISTINGS + """
				JOIN reviews r ON r.listing_id = l.id
				WHERE ar.type = 'LOW_RATING'
				  AND r.rating <= coalesce(ar.threshold, 2)
				  AND r.first_seen_at >= :since
				  AND r.posted_at >= l.created_at - interval '1 day'
				ORDER BY r.id
				""")
			.param("since", utc(since))
			.query(LowRating.class)
			.list()
			.stream()
			.map((row) -> new Detection(row.ruleId(), "review:" + row.reviewId(), new AlertMessage(
					"%s★ review of %s on %s".formatted(row.rating(), row.displayName(), row.store().displayName()),
					"%s\n\n%s%s".formatted((row.text() != null) ? "\"" + row.text() + "\"" : "(no comment)",
							"by " + row.author(),
							(row.productVersion() != null) ? ", on version " + row.productVersion() : ""))))
			.toList();
	}

	/**
	 * Listings whose latest snapshot, from today or yesterday, shows another version than
	 * the one before.
	 */
	List<Detection> newVersions(LocalDate today) {
		return this.jdbc
			.sql("""
					SELECT ar.id AS rule_id, l.id AS listing_id, e.display_name, l.store, cur.version, prev.version AS previous
					"""
					+ RULE_LISTINGS
					+ """
							JOIN LATERAL (SELECT taken_on, version FROM snapshots s WHERE s.listing_id = l.id
							              ORDER BY taken_on DESC LIMIT 1) cur ON true
							JOIN LATERAL (SELECT version FROM snapshots s WHERE s.listing_id = l.id AND s.taken_on < cur.taken_on
							              ORDER BY taken_on DESC LIMIT 1) prev ON true
							WHERE ar.type = 'NEW_VERSION'
							  AND cur.taken_on >= CAST(:today AS date) - 1
							  AND cur.version IS NOT NULL
							  AND cur.version IS DISTINCT FROM prev.version
							ORDER BY l.id
							""")
			.param("today", today)
			.query(NewVersion.class)
			.list()
			.stream()
			.map((row) -> new Detection(row.ruleId(), "version:" + row.listingId() + ":" + row.version(),
					new AlertMessage(
							"%s %s is on %s".formatted(row.displayName(), row.version(), row.store().displayName()),
							(row.previous() != null) ? "The version before was " + row.previous() + "."
									: "The first version ExtPulse sees with a number.")))
			.toList();
	}

	/**
	 * A day's gain on a listing of at least the rule's threshold (default 10) and more
	 * than twice its usual daily gain over the 14 days before. Needs two consecutive days
	 * and two weeks of history.
	 */
	List<Detection> installSpikes(LocalDate today) {
		return this.jdbc.sql("""
				SELECT ar.id AS rule_id, l.id AS listing_id, e.display_name, l.store, cur.taken_on,
				       cur.installs - prev.installs AS gain,
				       (prev.installs - base.installs)::numeric / (prev.taken_on - base.taken_on) AS usual
				""" + RULE_LISTINGS + """
				JOIN LATERAL (SELECT taken_on, installs FROM snapshots s WHERE s.listing_id = l.id
				              ORDER BY taken_on DESC LIMIT 1) cur ON true
				JOIN LATERAL (SELECT taken_on, installs FROM snapshots s WHERE s.listing_id = l.id
				              AND s.taken_on < cur.taken_on ORDER BY taken_on DESC LIMIT 1) prev ON true
				JOIN LATERAL (SELECT taken_on, installs FROM snapshots s WHERE s.listing_id = l.id
				              AND s.taken_on <= prev.taken_on - 14 ORDER BY taken_on DESC LIMIT 1) base ON true
				WHERE ar.type = 'INSTALL_SPIKE'
				  AND cur.taken_on >= CAST(:today AS date) - 1
				  AND cur.taken_on - prev.taken_on = 1
				  AND cur.installs - prev.installs >= coalesce(ar.threshold, 10)
				  AND cur.installs - prev.installs
				      > 2 * (prev.installs - base.installs)::numeric / (prev.taken_on - base.taken_on)
				ORDER BY l.id
				""")
			.param("today", today)
			.query(Spike.class)
			.list()
			.stream()
			.map((row) -> new Detection(row.ruleId(), "spike:" + row.listingId() + ":" + row
				.takenOn(), new AlertMessage(
						"%s: %s installs on %s on %s".formatted(row.displayName(), signed(row.gain()),
								row.store().displayName(), row.takenOn().format(DAY_MONTH)),
						"Usually about %s a day over the two weeks before.".formatted(
								row.usual().setScale(1, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()))))
			.toList();
	}

	/**
	 * Listings with no new snapshot for 2 days, or never collected 2 days after being
	 * added. One alert per outage: the key is the last day that was collected.
	 */
	List<Detection> failingListings(LocalDate today, Instant now) {
		return this.jdbc.sql("""
				SELECT ar.id AS rule_id, l.id AS listing_id, e.display_name, l.store, l.external_id,
				       last.taken_on AS last_collected_on,
				       (SELECT message FROM collection_run_errors err WHERE err.listing_id = l.id
				        ORDER BY err.run_id DESC LIMIT 1) AS last_error
				""" + RULE_LISTINGS + """
				LEFT JOIN LATERAL (SELECT taken_on FROM snapshots s WHERE s.listing_id = l.id
				                   ORDER BY taken_on DESC LIMIT 1) last ON true
				WHERE ar.type = 'COLLECTION_FAILING'
				  AND (last.taken_on <= CAST(:today AS date) - 2
				       OR (last.taken_on IS NULL AND l.created_at < CAST(:now AS timestamptz) - interval '2 days'))
				ORDER BY l.id
				""")
			.param("today", today)
			.param("now", utc(now))
			.query(Failing.class)
			.list()
			.stream()
			.map((row) -> new Detection(row.ruleId(),
					"failing:" + row.listingId() + ":"
							+ ((row.lastCollectedOn() != null) ? row.lastCollectedOn() : "never"),
					new AlertMessage(
							"No new numbers for %s on %s %s".formatted(row.displayName(), row.store().displayName(),
									(row.lastCollectedOn() != null) ? "since " + row.lastCollectedOn()
											: "since it was added"),
							"Listing %s.%s".formatted(row.externalId(),
									(row.lastError() != null) ? " Last error: " + row.lastError() : ""))))
			.toList();
	}

	/**
	 * Extensions whose installs across their stores passed a round number with the latest
	 * collection (see {@link AlertType#MILESTONE}). Only listings collected today or
	 * yesterday add to the gain, and a listing's first snapshot adds nothing: adding a
	 * listing is not a milestone. Passing the same number again after a dip doesn't alert
	 * twice (the key is the number).
	 */
	List<Detection> milestones(LocalDate today) {
		return this.jdbc.sql("""
				SELECT ar.id AS rule_id, e.id AS extension_id, e.display_name,
				       sum(cur.installs) AS installs,
				       coalesce(sum(cur.installs - prev.installs)
				                FILTER (WHERE cur.taken_on >= CAST(:today AS date) - 1), 0) AS gain,
				       coalesce(sum(cur.installs - week.installs), 0) AS week_gain
				""" + RULE_LISTINGS + """
				JOIN LATERAL (SELECT taken_on, installs FROM snapshots s WHERE s.listing_id = l.id
				              ORDER BY taken_on DESC LIMIT 1) cur ON true
				LEFT JOIN LATERAL (SELECT installs FROM snapshots s WHERE s.listing_id = l.id
				                   AND s.taken_on < cur.taken_on ORDER BY taken_on DESC LIMIT 1) prev ON true
				LEFT JOIN LATERAL (SELECT installs FROM snapshots s WHERE s.listing_id = l.id
				                   AND s.taken_on <= cur.taken_on - 7 ORDER BY taken_on DESC LIMIT 1) week ON true
				WHERE ar.type = 'MILESTONE'
				GROUP BY ar.id, e.id, e.display_name
				ORDER BY ar.id, e.id
				""")
			.param("today", today)
			.query(Total.class)
			.list()
			.stream()
			.filter(Total::passedARoundNumber)
			.map((row) -> new Detection(row.ruleId(), "milestone:" + row.extensionId() + ":" + row.milestone(),
					new AlertMessage("🏁 %s passed %s installs".formatted(row.displayName(),
							SummaryReport.format(row.milestone())), row.text())))
			.toList();
	}

	/**
	 * One summary per rule of the period's kind (WEEKLY_SUMMARY or MONTHLY_SUMMARY): each
	 * extension's gain (in total and per store), the period before's, the reviews first
	 * seen in the period and, for a month, its best day.
	 */
	List<Detection> summaries(ReportPeriod period, ZoneId zone) {
		String type = period.monthly() ? "MONTHLY_SUMMARY" : "WEEKLY_SUMMARY";
		List<SummaryRow> rows = this.jdbc.sql("""
				SELECT ar.id AS rule_id, e.id AS extension_id, e.display_name, l.store,
				       (SELECT installs FROM snapshots s WHERE s.listing_id = l.id AND s.taken_on <= :last
				        ORDER BY taken_on DESC LIMIT 1) AS installs_end,
				       (SELECT installs FROM snapshots s WHERE s.listing_id = l.id AND s.taken_on <= :dayBefore
				        ORDER BY taken_on DESC LIMIT 1) AS installs_start,
				       (SELECT installs FROM snapshots s WHERE s.listing_id = l.id AND s.taken_on <= :dayBeforePrevious
				        ORDER BY taken_on DESC LIMIT 1) AS installs_before
				""" + RULE_LISTINGS + """
				WHERE ar.type = :type
				ORDER BY ar.id, e.id
				""")
			.param("type", type)
			.param("last", period.last())
			.param("dayBefore", period.first().minusDays(1))
			.param("dayBeforePrevious", period.previous().first().minusDays(1))
			.query(SummaryRow.class)
			.list();
		List<ReviewRow> reviews = this.jdbc.sql("""
				SELECT ar.id AS rule_id, e.display_name, l.store, r.rating, r.text, r.author
				""" + RULE_LISTINGS + """
				JOIN reviews r ON r.listing_id = l.id
				WHERE ar.type = :type
				  AND r.first_seen_at >= :from AND r.first_seen_at < :to
				ORDER BY ar.id, r.rating, r.first_seen_at, r.id
				""")
			.param("type", type)
			.param("from", period.first().atStartOfDay(zone).toOffsetDateTime())
			.param("to", period.last().plusDays(1).atStartOfDay(zone).toOffsetDateTime())
			.query(ReviewRow.class)
			.list();
		Map<Long, BestDay> bestDays = period.monthly() ? bestDays(type, period) : Map.of();
		Map<Long, Map<Long, List<SummaryRow>>> byRule = rows.stream()
			.collect(Collectors.groupingBy(SummaryRow::ruleId, LinkedHashMap::new,
					Collectors.groupingBy(SummaryRow::extensionId, LinkedHashMap::new, Collectors.toList())));
		List<Detection> summaries = new ArrayList<>();
		byRule.forEach((rule, extensions) -> {
			List<NewReview> ruleReviews = reviews.stream()
				.filter((review) -> review.ruleId() == rule)
				.map((review) -> new NewReview(review.displayName(), review.store(), review.rating(), review.text(),
						review.author()))
				.toList();
			SummaryReport report = SummaryReport.of(period, List.copyOf(extensions.values()), ruleReviews,
					bestDays.get(rule));
			summaries.add(new Detection(rule, period.dedupKey(),
					new AlertMessage(report.title(), report.text(), this.mail.html(report))));
		});
		return summaries;
	}

	/**
	 * Each rule's day with the biggest gain across its listings. A day counts a listing
	 * only when the day before was collected too, so a gap doesn't add two days into one.
	 * The earliest day wins a tie.
	 */
	private Map<Long, BestDay> bestDays(String type, ReportPeriod period) {
		Map<Long, BestDay> best = new LinkedHashMap<>();
		this.jdbc.sql("""
				SELECT ar.id AS rule_id, cur.taken_on AS day, sum(cur.installs - prev.installs) AS gain
				""" + RULE_LISTINGS + """
				JOIN snapshots cur ON cur.listing_id = l.id AND cur.taken_on BETWEEN :first AND :last
				JOIN snapshots prev ON prev.listing_id = l.id AND prev.taken_on = cur.taken_on - 1
				WHERE ar.type = :type
				GROUP BY ar.id, cur.taken_on
				ORDER BY ar.id, gain DESC, cur.taken_on
				""")
			.param("type", type)
			.param("first", period.first())
			.param("last", period.last())
			.query(DayGain.class)
			.list()
			.forEach((row) -> best.putIfAbsent(row.ruleId(), new BestDay(row.day(), row.gain())));
		return best;
	}

	private static OffsetDateTime utc(Instant instant) {
		return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
	}

	static String signed(long value) {
		return ((value >= 0) ? "+" : "") + NumberFormat.getIntegerInstance(Locale.ENGLISH).format(value);
	}

	/** One thing to alert about: the rule, what it is about, and the words. */
	record Detection(long ruleId, String dedupKey, AlertMessage message) {
	}

	record LowRating(long ruleId, long reviewId, String displayName, Store store, int rating, String text,
			String author, String productVersion) {
	}

	record NewVersion(long ruleId, long listingId, String displayName, Store store, String version, String previous) {
	}

	record Spike(long ruleId, long listingId, String displayName, Store store, LocalDate takenOn, long gain,
			BigDecimal usual) {
	}

	record Failing(long ruleId, long listingId, String displayName, Store store, String externalId,
			LocalDate lastCollectedOn, String lastError) {
	}

	/**
	 * An extension's installs across its stores now, what the latest collection added and
	 * what the last 7 days added.
	 */
	record Total(long ruleId, long extensionId, String displayName, long installs, long gain, long weekGain) {

		long milestone() {
			return SummaryReport.roundNumberAtOrBelow(this.installs);
		}

		boolean passedARoundNumber() {
			return this.gain > 0 && milestone() > 0 && milestone() > this.installs - this.gain;
		}

		/**
		 * "2,004 installs across its stores (+12 in the latest numbers). Next: 3,000,
		 * about 9 weeks away at last week's pace (+112)."
		 */
		String text() {
			long next = SummaryReport.nextRoundNumber(this.installs);
			String now = "%s installs across its stores (%s in the latest numbers). Next: %s"
				.formatted(SummaryReport.format(this.installs), signed(this.gain), SummaryReport.format(next));
			if (this.weekGain <= 0) {
				return now + ".";
			}
			long toGo = next - this.installs;
			long days = Math.ceilDiv(toGo * 7, this.weekGain);
			return "%s, %s away at last week's pace (%s).".formatted(now,
					new SummaryReport.Milestone(this.displayName, next, toGo, days).eta(), signed(this.weekGain));
		}

	}

	record SummaryRow(long ruleId, long extensionId, String displayName, Store store, Long installsEnd,
			Long installsStart, Long installsBefore) {
	}

	record DayGain(long ruleId, LocalDate day, long gain) {
	}

	record ReviewRow(long ruleId, String displayName, Store store, int rating, String text, String author) {
	}

}
