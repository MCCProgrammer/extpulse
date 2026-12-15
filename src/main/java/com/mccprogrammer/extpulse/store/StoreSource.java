package com.mccprogrammer.extpulse.store;

import java.util.List;
import java.util.Optional;

/**
 * One store, seen from the rest of the application. Adding a store means writing one more
 * implementation; nothing else changes.
 */
public interface StoreSource {

	Store store();

	/**
	 * Every extension the publisher has on this store, or an empty list when the
	 * publisher isn't there.
	 */
	List<DiscoveredListing> discover(String publisher);

	/**
	 * What the store shows for one listing right now.
	 * @param externalId the listing's ID on this store
	 * @throws ListingNotFoundException if the store doesn't have it
	 * @throws StoreException if the store can't be reached or answers in an unexpected
	 * way
	 */
	ListingStats fetchStats(String externalId);

	/**
	 * The listing's name, publisher and page, with what {@link #fetchStats} gives.
	 * @param externalId the listing's ID on this store
	 * @throws ListingNotFoundException if the store doesn't have it
	 * @throws StoreException if the store can't be reached or answers in an unexpected
	 * way
	 */
	ListingProfile fetchProfile(String externalId);

	/**
	 * What the listing's extension declares: categories, tags and its package.json's
	 * contributions. Empty where the store doesn't show them (the Chrome Web Store).
	 * @param externalId the listing's ID on this store
	 * @throws ListingNotFoundException if the store doesn't have it
	 * @throws StoreException if the store can't be reached or answers in an unexpected
	 * way
	 */
	default Optional<ListingFeatures> fetchFeatures(String externalId) {
		return Optional.empty();
	}

	/**
	 * The store's own search for a term, in the order it shows them, with the first
	 * {@link SearchResults#PAGE_SIZE} listings. Empty where the store's search can't be
	 * read (the Chrome Web Store).
	 * @throws StoreException if the store can't be reached or answers in an unexpected
	 * way
	 */
	default Optional<SearchResults> search(String term) {
		return Optional.empty();
	}

	/**
	 * The listing's latest reviews, up to 100, without deleted or hidden ones.
	 * @throws ListingNotFoundException if the store doesn't have the listing
	 * @throws StoreException if the store can't be reached or answers in an unexpected
	 * way
	 */
	List<StoreReview> fetchReviews(String externalId);

}
