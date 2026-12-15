package com.mccprogrammer.extpulse.catalog;

import java.sql.Types;
import java.time.Clock;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import com.mccprogrammer.extpulse.ApiProblem;
import com.mccprogrammer.extpulse.store.ListingNotFoundException;
import com.mccprogrammer.extpulse.store.ListingProfile;
import com.mccprogrammer.extpulse.store.ListingStats;
import com.mccprogrammer.extpulse.store.Store;
import com.mccprogrammer.extpulse.store.StoreException;
import com.mccprogrammer.extpulse.store.StoreSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * The competitors users follow and their daily numbers. A competitor is named from its
 * store when it is added, and gets that day's numbers at once, so it can be compared
 * straight away.
 */
@Service
public class Competitors {

	private static final Logger logger = LoggerFactory.getLogger(Competitors.class);

	/** Enough to see where an extension stands; more is a market study. */
	static final int MAX_PER_EXTENSION = 10;

	private final JdbcClient jdbc;

	private final CatalogService catalog;

	private final Map<Store, StoreSource> sources = new EnumMap<>(Store.class);

	private final Clock clock;

	Competitors(JdbcClient jdbc, CatalogService catalog, List<StoreSource> sources, Clock clock) {
		this.jdbc = jdbc;
		this.catalog = catalog;
		this.clock = clock;
		sources.forEach((source) -> this.sources.put(source.store(), source));
	}

	/**
	 * Follows a listing as a competitor of one of the user's extensions.
	 * @param idOrAddress the listing's ID on the store, or the address of its page
	 */
	public Competitor add(long userId, long extensionId, Store store, String idOrAddress) {
		this.catalog.requireOwnedExtension(userId, extensionId);
		String externalId = ListingAddress.externalId(store, idOrAddress);
		if (ownListing(userId, store, externalId)) {
			throw ApiProblem.of(HttpStatus.BAD_REQUEST, externalId + " is one of your own listings");
		}
		if (of(extensionId).size() >= MAX_PER_EXTENSION) {
			throw ApiProblem.of(HttpStatus.CONFLICT,
					"An extension can have up to " + MAX_PER_EXTENSION + " competitors; remove one first");
		}
		ListingProfile profile = profile(store, externalId);
		Competitor competitor;
		try {
			competitor = this.jdbc.sql("""
					INSERT INTO competitors (extension_id, store, external_id, display_name, publisher, url)
					VALUES (:extension, :store, :externalId, :displayName, :publisher, :url)
					RETURNING id, extension_id, store, external_id, display_name, publisher, url""")
				.param("extension", extensionId)
				.param("store", store.name())
				.param("externalId", externalId)
				.param("displayName", profile.displayName())
				.param("publisher", profile.publisher(), Types.VARCHAR)
				.param("url", profile.url())
				.query(Competitor.class)
				.single();
		}
		catch (DuplicateKeyException ex) {
			throw ApiProblem.of(HttpStatus.CONFLICT, profile.displayName() + " is already a competitor", ex);
		}
		saveSnapshot(competitor.id(), LocalDate.now(this.clock), profile.stats());
		return competitor;
	}

	/** Stops following a competitor; its numbers go with it. */
	public void remove(long userId, long competitorId) {
		int removed = this.jdbc.sql("""
				DELETE FROM competitors c USING extensions e, publishers p
				WHERE c.id = :id AND e.id = c.extension_id AND p.id = e.publisher_id AND p.user_id = :user""")
			.param("id", competitorId)
			.param("user", userId)
			.update();
		if (removed == 0) {
			throw ApiProblem.of(HttpStatus.NOT_FOUND, "You have no competitor " + competitorId);
		}
	}

	/** The competitors of one extension, by store and name. */
	public List<Competitor> of(long extensionId) {
		return this.jdbc.sql("""
				SELECT id, extension_id, store, external_id, display_name, publisher, url FROM competitors
				WHERE extension_id = :extension ORDER BY store, display_name, id""")
			.param("extension", extensionId)
			.query(Competitor.class)
			.list();
	}

	/** Every competitor of every user, for the daily collection. */
	public List<Competitor> all() {
		return this.jdbc
			.sql("""
					SELECT id, extension_id, store, external_id, display_name, publisher, url FROM competitors ORDER BY id""")
			.query(Competitor.class)
			.list();
	}

	/** The day's numbers; a second write on the same day replaces them. */
	public void saveSnapshot(long competitorId, LocalDate takenOn, ListingStats stats) {
		this.jdbc.sql("""
				INSERT INTO competitor_snapshots (competitor_id, taken_on, installs, rating_avg, rating_count, version)
				VALUES (:competitor, :takenOn, :installs, :ratingAvg, :ratingCount, :version)
				ON CONFLICT (competitor_id, taken_on) DO UPDATE SET
				    installs = EXCLUDED.installs,
				    rating_avg = EXCLUDED.rating_avg,
				    rating_count = EXCLUDED.rating_count,
				    version = EXCLUDED.version,
				    collected_at = now()
				""")
			.param("competitor", competitorId)
			.param("takenOn", takenOn)
			.param("installs", stats.installs())
			.param("ratingAvg", stats.ratingAvg(), Types.NUMERIC)
			.param("ratingCount", stats.ratingCount())
			.param("version", stats.version(), Types.VARCHAR)
			.update();
	}

	private boolean ownListing(long userId, Store store, String externalId) {
		return this.jdbc.sql("""
				SELECT count(*) > 0 FROM listings l
				JOIN extensions e ON e.id = l.extension_id
				JOIN publishers p ON p.id = e.publisher_id
				WHERE p.user_id = :user AND l.store = :store AND lower(l.external_id) = lower(:externalId)""")
			.param("user", userId)
			.param("store", store.name())
			.param("externalId", externalId)
			.query(Boolean.class)
			.single();
	}

	private ListingProfile profile(Store store, String externalId) {
		try {
			return this.sources.get(store).fetchProfile(externalId);
		}
		catch (ListingNotFoundException ex) {
			throw ApiProblem.of(HttpStatus.UNPROCESSABLE_CONTENT, store.displayName() + " has no listing " + externalId,
					ex);
		}
		catch (IllegalArgumentException ex) {
			throw ApiProblem.of(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
		}
		catch (StoreException ex) {
			logger.warn("Reading {} on {} failed", externalId, store, ex);
			throw ApiProblem.of(HttpStatus.BAD_GATEWAY, store.displayName() + " could not be read; try again later.",
					ex);
		}
	}

}
