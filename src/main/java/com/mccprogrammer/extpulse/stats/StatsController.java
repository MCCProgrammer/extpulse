package com.mccprogrammer.extpulse.stats;

import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

import com.mccprogrammer.extpulse.ApiProblem;
import com.mccprogrammer.extpulse.auth.AuthenticatedAccount;
import com.mccprogrammer.extpulse.stats.FeatureComparison.Comparison;
import com.mccprogrammer.extpulse.stats.SearchPositions.Position;
import com.mccprogrammer.extpulse.stats.Standings.Standing;
import com.mccprogrammer.extpulse.stats.StatsService.ExtensionOverview;
import com.mccprogrammer.extpulse.stats.StatsService.Granularity;
import com.mccprogrammer.extpulse.stats.StatsService.Series;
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

	private final Standings standings;

	private final SearchPositions searchPositions;

	private final FeatureComparison features;

	StatsController(StatsService stats, Standings standings, SearchPositions searchPositions,
			FeatureComparison features) {
		this.stats = stats;
		this.standings = standings;
		this.searchPositions = searchPositions;
		this.features = features;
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
	 * Where the extension stands among its competitors on each store they are on: every
	 * listing by installs, with the last 7 and 30 days' gains, and your place.
	 */
	@GetMapping("/api/extensions/{id}/competitors")
	List<Standing> competitors(@AuthenticationPrincipal Jwt token, @PathVariable long id) {
		return this.standings.of(AuthenticatedAccount.id(token), id);
	}

	/**
	 * What your extension and its competitors on a VS Code store (VS_MARKETPLACE or
	 * OPEN_VSX) declare: categories, tags, commands, settings and other contributions,
	 * and the tags and categories they use that you don't. Read from the stores, kept for
	 * 12 hours.
	 */
	@GetMapping("/api/extensions/{id}/competitors/features")
	Comparison features(@AuthenticationPrincipal Jwt token, @PathVariable long id, @RequestParam Store store) {
		return this.features.of(AuthenticatedAccount.id(token), id, store);
	}

	/**
	 * Where the extension comes up for each search term you follow: its place today (out
	 * of the first 100), a week before, at best in the last 30 days, and the first 10
	 * results.
	 */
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
