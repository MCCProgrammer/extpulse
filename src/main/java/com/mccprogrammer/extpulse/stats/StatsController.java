package com.mccprogrammer.extpulse.stats;

import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

import com.mccprogrammer.extpulse.ApiProblem;
import com.mccprogrammer.extpulse.auth.AuthenticatedAccount;
import com.mccprogrammer.extpulse.stats.SearchPositions.Position;
import com.mccprogrammer.extpulse.stats.StatsService.ExtensionOverview;
import com.mccprogrammer.extpulse.stats.StatsService.Granularity;
import com.mccprogrammer.extpulse.stats.StatsService.Series;
import com.mccprogrammer.extpulse.stats.StoreSearch.Search;

import com.mccprogrammer.extpulse.store.Store;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class StatsController {

	private final StatsService stats;

	private final SearchPositions searchPositions;

	private final StoreSearch storeSearch;

	StatsController(StatsService stats, SearchPositions searchPositions, StoreSearch storeSearch) {
		this.stats = stats;
		this.searchPositions = searchPositions;
		this.storeSearch = storeSearch;
	}

	/**
	 * Your extensions with their installs today and the gain over the last 7 days,
	 * largest first.
	 */
	@GetMapping("/api/extensions")
	List<ExtensionOverview> extensions(@AuthenticationPrincipal Jwt token) {
		return this.stats.overview(AuthenticatedAccount.id(token));
	}

	/**
	 * Installs over time, in total and per store. Dates are days in Lisbon; the default
	 * range is the last 30 days.
	 */
	@GetMapping("/api/extensions/{id}/stats")
	Series series(@AuthenticationPrincipal Jwt token, @PathVariable long id,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(defaultValue = "day") String granularity) {
		return this.stats.series(AuthenticatedAccount.id(token), id, from, to, granularity(granularity));
	}

	/**
	 * When the extension should reach its next three round numbers (and {@code goal}, if
	 * given), from a straight line fitted to its installs over the last 90 days. 422
	 * while fewer than 14 days are collected.
	 */
	@GetMapping("/api/extensions/{id}/forecast")
	Forecast forecast(@AuthenticationPrincipal Jwt token, @PathVariable long id,
			@RequestParam(required = false) Long goal) {
		return this.stats.forecast(AuthenticatedAccount.id(token), id, goal)
			.orElseThrow(() -> ApiProblem.of(HttpStatus.UNPROCESSABLE_CONTENT,
					"Not enough days collected yet: a forecast needs " + Forecast.MIN_DAYS));
	}

	/**
	 * Where the extension comes up for each search term you follow: its place today (out
	 * of the first 100), a week before, at best in the last 30 days, and the first 10
	 * results.
	 */
	/**
	 * A store's search right now (VS_MARKETPLACE or OPEN_VSX), for any words: the first
	 * 100 results in the store's order, with your extensions marked and the place of
	 * each. Up to 20 searches a minute per store, for everyone together.
	 */
	@GetMapping("/api/search")
	Search search(@AuthenticationPrincipal Jwt token, @RequestParam Store store, @RequestParam String q) {
		return this.storeSearch.search(AuthenticatedAccount.id(token), store, q);
	}

	@GetMapping("/api/extensions/{id}/search-positions")
	List<Position> searchPositions(@AuthenticationPrincipal Jwt token, @PathVariable long id) {
		return this.searchPositions.of(AuthenticatedAccount.id(token), id);
	}

	private static Granularity granularity(String value) {
		try {
			return Granularity.valueOf(value.toUpperCase(Locale.ROOT));
		}
		catch (IllegalArgumentException ex) {
			throw ApiProblem.of(HttpStatus.BAD_REQUEST, "granularity must be day or week");
		}
	}

}
