package com.mccprogrammer.extpulse.stats;

import java.util.List;
import java.util.Optional;

import com.mccprogrammer.extpulse.store.DiscoveredListing;
import com.mccprogrammer.extpulse.store.ListingStats;
import com.mccprogrammer.extpulse.store.SearchResults;
import com.mccprogrammer.extpulse.store.Store;
import com.mccprogrammer.extpulse.store.StoreException;
import com.mccprogrammer.extpulse.store.StoreReview;
import com.mccprogrammer.extpulse.store.StoreSource;
import org.junit.jupiter.api.Test;

import org.springframework.web.ErrorResponseException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/**
 * The instant search's limit, without a database: the store fails before one is needed.
 */
class StoreSearchTests {

	@Test
	void eachStoreTakesSoManySearchesAMinuteFromEveryoneTogether() {
		StoreSearch search = new StoreSearch(null, List.of(new DownStore()));

		for (int i = 0; i < StoreSearch.PER_MINUTE; i++) {
			assertThat(status(search)).isEqualTo(502);
		}
		assertThat(status(search)).isEqualTo(429);
	}

	private static int status(StoreSearch search) {
		return catchThrowableOfType(ErrorResponseException.class, () -> search.search(1, Store.OPEN_VSX, "markdown"))
			.getStatusCode()
			.value();
	}

	private static final class DownStore implements StoreSource {

		@Override
		public Store store() {
			return Store.OPEN_VSX;
		}

		@Override
		public Optional<SearchResults> search(String term) {
			throw new StoreException(Store.OPEN_VSX, "down");
		}

		@Override
		public List<DiscoveredListing> discover(String publisher) {
			return List.of();
		}

		@Override
		public ListingStats fetchStats(String externalId) {
			throw new UnsupportedOperationException();
		}

		@Override
		public List<StoreReview> fetchReviews(String externalId) {
			return List.of();
		}

	}

}
