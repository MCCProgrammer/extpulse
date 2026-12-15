package com.mccprogrammer.extpulse.collection;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import com.mccprogrammer.extpulse.TestcontainersConfiguration;
import com.mccprogrammer.extpulse.catalog.Competitors;
import com.mccprogrammer.extpulse.catalog.ListingRepository;
import com.mccprogrammer.extpulse.catalog.SearchTerms;
import com.mccprogrammer.extpulse.reviews.ReviewWriter;
import com.mccprogrammer.extpulse.store.ListingStats;
import com.mccprogrammer.extpulse.store.SearchHit;
import com.mccprogrammer.extpulse.store.SearchResults;
import com.mccprogrammer.extpulse.store.Store;
import com.mccprogrammer.extpulse.store.StoreException;
import com.mccprogrammer.extpulse.store.StoreReview;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The collection against a real PostgreSQL, with fake stores. No test transaction: the
 * collection commits as it goes, and that is part of what is tested.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = "extpulse.collection.cron=-")
class CollectionServiceTests {

	private static final ZoneId LISBON = ZoneId.of("Europe/Lisbon");

	private static final Instant MORNING = Instant.parse("2026-10-26T06:00:00Z");

	@Autowired
	private ListingRepository listings;

	@Autowired
	private Competitors competitors;

	@Autowired
	private SearchTerms searchTerms;

	@Autowired
	private CollectionRunRepository runs;

	@Autowired
	private SnapshotWriter snapshots;

	@Autowired
	private ReviewWriter reviews;

	@Autowired
	private JdbcClient jdbc;

	private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

	private final FakeStoreSource marketplace = new FakeStoreSource(Store.VS_MARKETPLACE);

	private final FakeStoreSource openVsx = new FakeStoreSource(Store.OPEN_VSX);

	private long marketplaceListing;

	private long extension;

	private long openVsxListing;

	@BeforeEach
	void createTwoListingsOfOneExtension() {
		this.jdbc.sql("DELETE FROM collection_runs").update();
		this.jdbc.sql("DELETE FROM users").update();
		long user = id("INSERT INTO users (email, password_hash) VALUES ('miguel@example.com', 'x') RETURNING id");
		long publisher = id(
				"INSERT INTO publishers (user_id, name) VALUES (" + user + ", 'MCCProgrammer') RETURNING id");
		long extension = id("INSERT INTO extensions (publisher_id, display_name) VALUES (" + publisher
				+ ", 'Diff Checker') RETURNING id");
		this.marketplaceListing = id("INSERT INTO listings (extension_id, store, external_id) VALUES (" + extension
				+ ", 'VS_MARKETPLACE', 'MCCProgrammer.diff-checker') RETURNING id");
		this.openVsxListing = id("INSERT INTO listings (extension_id, store, external_id) VALUES (" + extension
				+ ", 'OPEN_VSX', 'MCCProgrammer/diff-checker') RETURNING id");
		this.extension = extension;
	}

	@Test
	void competitorsGetTheirNumbersWithoutCountingInTheRun() {
		long onMarketplace = competitor("VS_MARKETPLACE", "someone.differ");
		long onOpenVsx = competitor("OPEN_VSX", "someone/differ");
		this.marketplace.answers(new ListingStats(5000, new BigDecimal("4.50"), 12, "2.0.0"));
		this.openVsx.fails(new StoreException(Store.OPEN_VSX, "down"));

		CollectionRun run = collectAt(MORNING);

		// Only the own Open VSX listing counts as a failure.
		assertThat(run.getListingsSucceeded()).isEqualTo(1);
		assertThat(run.getListingsFailed()).isEqualTo(1);
		assertThat(this.jdbc.sql("""
				SELECT competitor_id, taken_on::text, installs, rating_avg::text, rating_count, version
				FROM competitor_snapshots ORDER BY competitor_id""").query().listOfRows())
			.containsExactly(Map.of("competitor_id", onMarketplace, "taken_on", "2026-10-26", "installs", 5000L,
					"rating_avg", "4.50", "rating_count", 12, "version", "2.0.0"));
		assertThat(this.meters.counter("extpulse.collection.competitors", "store", "OPEN_VSX", "outcome", "failed")
			.count()).isEqualTo(1);
		assertThat(onOpenVsx).isPositive();
	}

	@Test
	void searchTermsGetTheDaysPositionWithoutCountingInTheRun() {
		long onMarketplace = id("INSERT INTO search_terms (extension_id, store, term) VALUES (" + this.extension
				+ ", 'VS_MARKETPLACE', 'diff') RETURNING id");
		id("INSERT INTO search_terms (extension_id, store, term) VALUES (" + this.extension
				+ ", 'OPEN_VSX', 'diff') RETURNING id");
		this.marketplace.answers(new ListingStats(5000, null, 0, "2.0.0"))
			.searches(new SearchResults(2756, List.of(new SearchHit("someone.differ", "Differ", "Someone", 900),
					new SearchHit("mccprogrammer.DIFF-CHECKER", "Diff Checker", "MCCProgrammer", 1764))));
		this.openVsx.answers(new ListingStats(1450, null, 0, "0.3.0"))
			.searchFails(new StoreException(Store.OPEN_VSX, "down"));

		CollectionRun run = collectAt(MORNING);

		assertThat(run.getListingsFailed()).isZero();
		assertThat(this.jdbc.sql("SELECT search_term_id, taken_on::text, position, results FROM search_ranks")
			.query()
			.listOfRows()).containsExactly(
					Map.of("search_term_id", onMarketplace, "taken_on", "2026-10-26", "position", 2, "results", 2756L));
		assertThat(this.meters.counter("extpulse.collection.search_terms", "store", "OPEN_VSX", "outcome", "failed")
			.count()).isEqualTo(1);
		assertThat(this.meters
			.counter("extpulse.collection.search_terms", "store", "VS_MARKETPLACE", "outcome", "collected")
			.count()).isEqualTo(1);
	}

	@Test
	void savesTodaysSnapshotOfEveryListing() {
		this.marketplace.answers(new ListingStats(1764, new BigDecimal("1.00"), 1, "0.3.0"));
		this.openVsx.answers(new ListingStats(1450, null, 0, "0.3.0"));

		CollectionRun run = collectAt(MORNING);

		assertThat(run.getStatus()).isEqualTo(CollectionRunStatus.SUCCEEDED);
		assertThat(run.getListingsSucceeded()).isEqualTo(2);
		assertThat(run.getStartedAt()).isEqualTo(MORNING);
		assertThat(run.getFinishedAt()).isEqualTo(MORNING);
		assertThat(snapshotsOf(this.marketplaceListing)).containsExactly(Map.of("taken_on", "2026-10-26", "installs",
				1764L, "rating_avg", "1.00", "rating_count", 1, "version", "0.3.0"));
		assertThat(snapshotsOf(this.openVsxListing)).singleElement()
			.satisfies(row -> assertThat(row).containsEntry("installs", 1450L).containsEntry("rating_avg", "none"));
	}

	@Test
	void runningTwiceOnTheSameDayUpdatesTheSnapshotInsteadOfAddingOne() {
		this.marketplace.answers(new ListingStats(1764, null, 0, "0.3.0"));
		this.openVsx.answers(new ListingStats(1450, null, 0, "0.3.0"));
		collectAt(MORNING);

		this.marketplace.answers(new ListingStats(1770, null, 0, "0.3.1"));
		CollectionRun second = collectAt(MORNING.plus(Duration.ofHours(4)));

		assertThat(second.getStatus()).isEqualTo(CollectionRunStatus.SUCCEEDED);
		assertThat(snapshotsOf(this.marketplaceListing)).singleElement()
			.satisfies(row -> assertThat(row).containsEntry("installs", 1770L).containsEntry("version", "0.3.1"));
	}

	@Test
	void theNextDayAddsANewSnapshot() {
		this.marketplace.answers(new ListingStats(1764, null, 0, "0.3.0"));
		this.openVsx.answers(new ListingStats(1450, null, 0, "0.3.0"));
		collectAt(MORNING);
		collectAt(MORNING.plus(Duration.ofDays(1)));

		assertThat(snapshotsOf(this.marketplaceListing)).extracting(row -> row.get("taken_on"))
			.containsExactly("2026-10-26", "2026-10-27");
	}

	@Test
	void theDayIsTheDayInLisbon() {
		this.marketplace.answers(new ListingStats(1764, null, 0, "0.3.0"));
		this.openVsx.answers(new ListingStats(1450, null, 0, "0.3.0"));

		// 23:30 UTC on 15 July is already 00:30 on 16 July in Lisbon (summer time,
		// UTC+1).
		collectAt(Instant.parse("2026-07-15T23:30:00Z"));

		assertThat(snapshotsOf(this.marketplaceListing)).extracting(row -> row.get("taken_on"))
			.containsExactly("2026-07-16");
	}

	@Test
	void aFailingStoreDoesNotStopTheOthers() {
		this.marketplace.fails(new StoreException(Store.VS_MARKETPLACE, "query failed"));
		this.openVsx.answers(new ListingStats(1450, null, 0, "0.3.0"));

		CollectionRun run = collectAt(MORNING);

		assertThat(run.getStatus()).isEqualTo(CollectionRunStatus.PARTIAL);
		assertThat(run.getListingsFailed()).isEqualTo(1);
		assertThat(snapshotsOf(this.openVsxListing)).hasSize(1);
		assertThat(snapshotsOf(this.marketplaceListing)).isEmpty();
		assertThat(this.jdbc
			.sql("SELECT listing_id, store, external_id, message FROM collection_run_errors WHERE run_id = :run")
			.param("run", run.getId())
			.query()
			.listOfRows())
			.containsExactly(Map.of("listing_id", this.marketplaceListing, "store", "VS_MARKETPLACE", "external_id",
					"MCCProgrammer.diff-checker", "message", "stats: VS_MARKETPLACE: query failed"));
	}

	@Test
	void metricsCountListingsByStoreAndOutcomeAndTimeTheRun() {
		this.marketplace.fails(new StoreException(Store.VS_MARKETPLACE, "query failed"));
		this.openVsx.answers(new ListingStats(1450, null, 0, "0.3.0"));

		collectAt(MORNING);

		assertThat(listings("VS_MARKETPLACE", "failed")).isEqualTo(1);
		assertThat(listings("OPEN_VSX", "collected")).isEqualTo(1);
		assertThat(this.meters.get("extpulse.collection.duration").tag("status", "PARTIAL").timer().count())
			.isEqualTo(1);
	}

	private double listings(String store, String outcome) {
		return this.meters.get("extpulse.collection.listings")
			.tags("store", store, "outcome", outcome)
			.counter()
			.count();
	}

	@Test
	void whenEveryListingFailsTheRunFailed() {
		this.marketplace.fails(new StoreException(Store.VS_MARKETPLACE, "query failed"));
		this.openVsx.fails(new StoreException(Store.OPEN_VSX, "503"));

		CollectionRun run = collectAt(MORNING);

		assertThat(run.getStatus()).isEqualTo(CollectionRunStatus.FAILED);
		assertThat(this.runs.findById(run.getId())).get()
			.satisfies(saved -> assertThat(saved.getStatus()).isEqualTo(CollectionRunStatus.FAILED));
	}

	@Test
	void savesReviewsAndUpdatesThemInsteadOfAddingThem() {
		this.marketplace.answers(new ListingStats(1764, null, 0, "0.3.0")).reviews(review("hard to see", null));
		this.openVsx.answers(new ListingStats(1450, null, 0, "0.3.0"));
		collectAt(MORNING);
		String firstSeen = reviewColumn("first_seen_at");

		this.marketplace.reviews(review("hard to see", "Thanks, fixed in 0.2.0"));
		collectAt(MORNING.plus(Duration.ofDays(1)));

		assertThat(this.jdbc.sql("SELECT count(*) FROM reviews").query(Long.class).single()).isEqualTo(1);
		assertThat(reviewColumn("reply")).isEqualTo("Thanks, fixed in 0.2.0");
		assertThat(reviewColumn("first_seen_at")).isEqualTo(firstSeen);
	}

	@Test
	void anEditedReviewIsUnreadAgain() {
		this.marketplace.answers(new ListingStats(1764, null, 0, "0.3.0")).reviews(review("hard to see", null));
		this.openVsx.answers(new ListingStats(1450, null, 0, "0.3.0"));
		collectAt(MORNING);
		this.jdbc.sql("UPDATE reviews SET read_at = now()").update();

		collectAt(MORNING.plus(Duration.ofHours(1)));
		assertThat(reviewColumn("read_at")).isNotNull();

		this.marketplace.reviews(review("hard to see, and now it crashes", null));
		collectAt(MORNING.plus(Duration.ofHours(2)));
		assertThat(reviewColumn("read_at")).isNull();
	}

	@Test
	void whenReviewsFailTheDaysNumbersAreStillSaved() {
		this.marketplace.answers(new ListingStats(1764, null, 0, "0.3.0"))
			.reviewsFail(new StoreException(Store.VS_MARKETPLACE, "reviews 500"));
		this.openVsx.answers(new ListingStats(1450, null, 0, "0.3.0"));

		CollectionRun run = collectAt(MORNING);

		assertThat(run.getStatus()).isEqualTo(CollectionRunStatus.PARTIAL);
		assertThat(snapshotsOf(this.marketplaceListing)).hasSize(1);
		assertThat(run.getErrors()).singleElement()
			.satisfies((error) -> assertThat(error.message()).isEqualTo("reviews: VS_MARKETPLACE: reviews 500"));
	}

	private static StoreReview review(String text, String reply) {
		return new StoreReview("326941", 1, text, "Reviewer 1", "0.1.1", Instant.parse("2026-01-29T15:11:13Z"), reply);
	}

	/** The one review's column as text, or null. */
	private String reviewColumn(String column) {
		List<String> values = this.jdbc.sql("SELECT " + column + "::text FROM reviews")
			.query((row, number) -> row.getString(1))
			.list();
		assertThat(values).hasSize(1);
		return values.getFirst();
	}

	private CollectionRun collectAt(Instant now) {
		ResilientStoreCalls calls = new ResilientStoreCalls(
				new CollectionProperties(2, Duration.ofMillis(1), Duration.ofMillis(1)));
		CollectionService service = new CollectionService(this.listings, this.competitors, this.searchTerms, this.runs,
				this.snapshots, this.reviews, calls, List.of(this.marketplace, this.openVsx), Clock.fixed(now, LISBON),
				(event) -> {
				}, this.meters);
		return service.collect();
	}

	private List<Map<String, Object>> snapshotsOf(long listing) {
		return this.jdbc.sql("""
				SELECT taken_on::text AS taken_on, installs, coalesce(rating_avg::text, 'none') AS rating_avg,
				       rating_count, version
				FROM snapshots WHERE listing_id = :listing ORDER BY taken_on""")
			.param("listing", listing)
			.query()
			.listOfRows();
	}

	private long competitor(String store, String externalId) {
		return id("INSERT INTO competitors (extension_id, store, external_id, display_name, url) VALUES ("
				+ this.extension + ", '" + store + "', '" + externalId
				+ "', 'Differ', 'https://example.com') RETURNING id");
	}

	private long id(String sql) {
		return this.jdbc.sql(sql).query(Long.class).single();
	}

}
