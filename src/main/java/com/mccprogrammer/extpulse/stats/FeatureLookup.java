package com.mccprogrammer.extpulse.stats;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.mccprogrammer.extpulse.store.ListingFeatures;
import com.mccprogrammer.extpulse.store.Store;
import com.mccprogrammer.extpulse.store.StoreSource;

import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Component;

/**
 * Reads what a listing declares from its store, through the {@code listing-features}
 * cache (Caffeine, 12 hours: see application.yaml). A failure isn't cached: it throws,
 * and the next look asks the store again.
 */
@Component
class FeatureLookup {

	private final Map<Store, StoreSource> sources = new EnumMap<>(Store.class);

	FeatureLookup(List<StoreSource> sources) {
		sources.forEach((source) -> this.sources.put(source.store(), source));
	}

	@Cacheable(cacheNames = "listing-features", key = "#store.name() + ':' + #externalId.toLowerCase()")
	public Optional<ListingFeatures> features(Store store, String externalId) {
		return this.sources.get(store).fetchFeatures(externalId);
	}

}
