package com.mccprogrammer.extpulse.stats;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import com.mccprogrammer.extpulse.ApiProblem;
import com.mccprogrammer.extpulse.catalog.CatalogService;
import com.mccprogrammer.extpulse.catalog.Competitor;
import com.mccprogrammer.extpulse.catalog.Competitors;
import com.mccprogrammer.extpulse.store.ListingFeatures;
import com.mccprogrammer.extpulse.store.Store;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * What an extension and its competitors on one store each declare, side by side: the
 * counts of commands, settings and the rest, and the tags and categories they use that it
 * doesn't. It compares what is declared, not how well it works.
 */
@Service
class FeatureComparison {

	private static final Logger logger = LoggerFactory.getLogger(FeatureComparison.class);

	private final JdbcClient jdbc;

	private final CatalogService catalog;

	private final Competitors competitors;

	private final FeatureLookup lookup;

	FeatureComparison(JdbcClient jdbc, CatalogService catalog, Competitors competitors, FeatureLookup lookup) {
		this.jdbc = jdbc;
		this.catalog = catalog;
		this.competitors = competitors;
		this.lookup = lookup;
	}

	Comparison of(long userId, long extensionId, Store store) {
		String name = this.catalog.requireOwnedExtension(userId, extensionId).getDisplayName();
		if (store == Store.CHROME_WEB_STORE) {
			throw ApiProblem.of(HttpStatus.BAD_REQUEST,
					"The Chrome Web Store doesn't show what an extension declares; compare on the VS Code stores");
		}
		List<Column> columns = new ArrayList<>();
		this.jdbc.sql("SELECT external_id, url FROM listings WHERE extension_id = :extension AND store = :store")
			.param("extension", extensionId)
			.param("store", store.name())
			.query((row, number) -> column(null, true, name, row.getString("url"), store, row.getString("external_id")))
			.list()
			.forEach(columns::add);
		for (Competitor competitor : this.competitors.of(extensionId)) {
			if (competitor.store() == store) {
				columns.add(column(competitor.id(), false, competitor.displayName(), competitor.url(), store,
						competitor.externalId()));
			}
		}
		if (columns.stream().noneMatch((column) -> !column.you())) {
			throw ApiProblem.of(HttpStatus.NOT_FOUND, name + " has no competitor on " + store.displayName());
		}
		Column you = columns.stream().filter(Column::you).findFirst().orElse(null);
		return new Comparison(extensionId, name, store, columns, missing(you, columns, ListingFeatures::tags),
				missing(you, columns, ListingFeatures::categories));
	}

	private Column column(Long competitorId, boolean you, String name, String url, Store store, String externalId) {
		try {
			return new Column(competitorId, you, name, url, this.lookup.features(store, externalId).orElse(null), null);
		}
		catch (RuntimeException ex) {
			logger.warn("Features of {} on {} failed: {}", externalId, store, ex.getMessage());
			return new Column(competitorId, you, name, url, null, "Couldn't be read from the store; try again later.");
		}
	}

	/**
	 * The values competitors use that you don't, with who uses each: the most used first.
	 * Compared ignoring case.
	 */
	private static List<Missing> missing(Column you, List<Column> columns,
			Function<ListingFeatures, List<String>> values) {
		Set<String> yours = new HashSet<>();
		if (you != null && you.features() != null) {
			values.apply(you.features()).forEach((value) -> yours.add(value.toLowerCase(Locale.ROOT)));
		}
		Map<String, Missing> missing = new LinkedHashMap<>();
		for (Column column : columns) {
			if (column.you() || column.features() == null) {
				continue;
			}
			for (String value : values.apply(column.features())) {
				String key = value.toLowerCase(Locale.ROOT);
				if (!yours.contains(key)) {
					missing.computeIfAbsent(key, (k) -> new Missing(value, new ArrayList<>()))
						.usedBy()
						.add(column.name());
				}
			}
		}
		return missing.values()
			.stream()
			.sorted(Comparator.comparingInt((Missing value) -> value.usedBy().size())
				.reversed()
				.thenComparing(Missing::value))
			.toList();
	}

	/**
	 * @param columns you first, when you are on this store, then each competitor
	 * @param missingTags tags competitors use and you don't, the most used first
	 */
	record Comparison(long extensionId, String displayName, Store store, List<Column> columns,
			List<Missing> missingTags, List<Missing> missingCategories) {
	}

	/**
	 * One extension: yours or a competitor's.
	 *
	 * @param features {@code null} when the store couldn't be read ({@code problem} says)
	 */
	record Column(Long competitorId, boolean you, String name, String url, ListingFeatures features, String problem) {
	}

	record Missing(String value, List<String> usedBy) {
	}

}
