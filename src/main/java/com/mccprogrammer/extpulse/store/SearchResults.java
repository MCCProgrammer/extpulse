package com.mccprogrammer.extpulse.store;

import java.util.List;

/**
 * What a store's search shows for a term, in the store's order.
 *
 * @param total how many listings match, as the store counts them
 * @param hits the first results, up to {@link #PAGE_SIZE}
 */
public record SearchResults(long total, List<SearchHit> hits) {

	/** One page of results: few people look further. */
	public static final int PAGE_SIZE = 100;

	public SearchResults {
		hits = List.copyOf(hits);
	}

	/**
	 * Where a listing comes, counted from 1, or {@code null} when it isn't in the
	 * results. IDs are compared without case, as the stores do.
	 */
	public Integer positionOf(String externalId) {
		for (int i = 0; i < this.hits.size(); i++) {
			if (this.hits.get(i).externalId().equalsIgnoreCase(externalId)) {
				return i + 1;
			}
		}
		return null;
	}

}
