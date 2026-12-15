package com.mccprogrammer.extpulse.publicpage;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Locale;

import com.mccprogrammer.extpulse.auth.PublicProfiles;
import com.mccprogrammer.extpulse.stats.StatsService;
import com.mccprogrammer.extpulse.stats.StatsService.ExtensionOverview;
import com.mccprogrammer.extpulse.stats.StatsService.ListingOverview;
import com.mccprogrammer.extpulse.store.Store;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.server.ResponseStatusException;

/**
 * What anyone can see without signing in: the home page, and for accounts that chose an
 * address, a portfolio page and installs badges. Numbers change once a day, so badges may
 * be cached for an hour (GitHub's image proxy does).
 * <p>
 * Each badge also comes as JSON for shields.io's endpoint badges
 * ({@code https://img.shields.io/endpoint?url=...}). The VS Code Marketplace only shows
 * badges from services it knows, shields.io among them, so that is the one to put in an
 * extension's README.
 * <p>
 * One store's installs, version or rating of an extension has a badge too: shields.io
 * retired its VS Code Marketplace badges, and these show the same from the day's
 * collection.
 * <p>
 * The exact numbers also come as JSON that any website may read from the browser, so a
 * portfolio can show live installs in its own style.
 */
@Controller
class PublicPages {

	private static final MediaType SVG = MediaType.valueOf("image/svg+xml");

	private static final Duration CACHE_SECONDS = Duration.ofHours(1);

	private static final CacheControl CACHE = CacheControl.maxAge(CACHE_SECONDS).cachePublic();

	private static final String NO_DATA = "no data yet";

	/** What a store badge can show. */
	static final List<String> METRICS = List.of("installs", "version", "rating");

	// Public, read-only and without cookies, so any origin may read it.
	private static final String ANY_ORIGIN = "*";

	private final PublicProfiles profiles;

	private final StatsService stats;

	PublicPages(PublicProfiles profiles, StatsService stats) {
		this.profiles = profiles;
		this.stats = stats;
	}

	@GetMapping("/")
	String home() {
		return "public/home";
	}

	@GetMapping("/p/{slug}")
	String portfolio(@PathVariable String slug, Model model) {
		List<ExtensionOverview> extensions = this.stats.overview(owner(slug));
		model.addAttribute("slug", slug);
		model.addAttribute("extensions", extensions);
		model.addAttribute("installs", extensions.stream().mapToLong(ExtensionOverview::installs).sum());
		return "public/portfolio";
	}

	/** Installs of every extension on the page, across stores. */
	@GetMapping("/p/{slug}/badge.svg")
	ResponseEntity<String> totalBadge(@PathVariable String slug) {
		long installs = this.stats.overview(owner(slug)).stream().mapToLong(ExtensionOverview::installs).sum();
		return badge(installs);
	}

	/** Installs of one extension, across the stores it is on. */
	@GetMapping("/p/{slug}/extensions/{id}/badge.svg")
	ResponseEntity<String> extensionBadge(@PathVariable String slug, @PathVariable long id) {
		return badge(extensionInstalls(slug, id));
	}

	/** {@link #totalBadge} for shields.io. */
	@GetMapping("/p/{slug}/badge.json")
	ResponseEntity<ShieldsBadge> totalShieldsBadge(@PathVariable String slug) {
		long installs = this.stats.overview(owner(slug)).stream().mapToLong(ExtensionOverview::installs).sum();
		return shieldsBadge(installs);
	}

	/** {@link #extensionBadge} for shields.io. */
	@GetMapping("/p/{slug}/extensions/{id}/badge.json")
	ResponseEntity<ShieldsBadge> extensionShieldsBadge(@PathVariable String slug, @PathVariable long id) {
		return shieldsBadge(extensionInstalls(slug, id));
	}

	/**
	 * One store's installs, version or rating of an extension: {@code store} is
	 * marketplace, open-vsx or chrome-web-store, {@code metric} installs, version or
	 * rating.
	 */
	@GetMapping("/p/{slug}/extensions/{id}/{store}/{metric}.svg")
	ResponseEntity<String> storeBadge(@PathVariable String slug, @PathVariable long id, @PathVariable String store,
			@PathVariable String metric) {
		String[] badge = storeBadgeText(slug, id, store, metric);
		return badge(badge[0], badge[1]);
	}

	/** {@link #storeBadge} for shields.io. */
	@GetMapping("/p/{slug}/extensions/{id}/{store}/{metric}.json")
	ResponseEntity<ShieldsBadge> storeShieldsBadge(@PathVariable String slug, @PathVariable long id,
			@PathVariable String store, @PathVariable String metric) {
		String[] badge = storeBadgeText(slug, id, store, metric);
		return shieldsBadge(badge[0], badge[1]);
	}

	/** Installs of the page's extensions and their total, as exact numbers. */
	@GetMapping("/p/{slug}/installs.json")
	ResponseEntity<PublicInstalls> installs(@PathVariable String slug) {
		List<ExtensionOverview> extensions = this.stats.overview(owner(slug));
		List<ExtensionInstalls> each = extensions.stream()
			.map((extension) -> new ExtensionInstalls(extension.id(), extension.displayName(), extension.installs()))
			.toList();
		return ResponseEntity.ok()
			.contentType(MediaType.APPLICATION_JSON)
			.cacheControl(CACHE)
			.header(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, ANY_ORIGIN)
			.body(new PublicInstalls(each.stream().mapToLong(ExtensionInstalls::installs).sum(), each));
	}

	private long extensionInstalls(String slug, long id) {
		return extension(slug, id).installs();
	}

	private ExtensionOverview extension(String slug, long id) {
		return this.stats.overview(owner(slug))
			.stream()
			.filter((candidate) -> candidate.id() == id)
			.findFirst()
			.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
	}

	/** The label and the value; 404 for a store or metric there is no badge for. */
	private String[] storeBadgeText(String slug, long id, String storeKey, String metric) {
		Store store = Store.ofSlug(storeKey).orElse(null);
		if (store == null || !METRICS.contains(metric)) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND);
		}
		ListingOverview listing = extension(slug, id).listings()
			.stream()
			.filter((candidate) -> candidate.store() == store)
			.findFirst()
			.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
		return new String[] { metric, storeBadgeValue(listing, metric) };
	}

	static String storeBadgeValue(ListingOverview listing, String metric) {
		return switch (metric) {
			case "installs" -> (listing.installs() != null) ? Badge.compact(listing.installs()) : NO_DATA;
			case "version" -> (listing.version() == null) ? NO_DATA
					: listing.version().startsWith("v") ? listing.version() : "v" + listing.version();
			default -> rating(listing.ratingAvg(), listing.ratingCount());
		};
	}

	/** 4.5/5 (12), as shields.io's rating badges read. */
	private static String rating(BigDecimal average, Integer count) {
		if (average == null || count == null || count == 0) {
			return "no ratings";
		}
		String text = String.format(Locale.ROOT, "%.1f", average);
		return (text.endsWith(".0") ? text.substring(0, text.length() - 2) : text) + "/5 (" + count + ")";
	}

	private long owner(String slug) {
		return this.profiles.ownerOf(slug).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
	}

	private static ResponseEntity<String> badge(long installs) {
		return badge("installs", Badge.compact(installs));
	}

	private static ResponseEntity<String> badge(String label, String value) {
		return ResponseEntity.ok().contentType(SVG).cacheControl(CACHE).body(Badge.svg(label, value));
	}

	private static ResponseEntity<ShieldsBadge> shieldsBadge(long installs) {
		return shieldsBadge("installs", Badge.compact(installs));
	}

	private static ResponseEntity<ShieldsBadge> shieldsBadge(String label, String value) {
		return ResponseEntity.ok()
			.contentType(MediaType.APPLICATION_JSON)
			.cacheControl(CACHE)
			.body(new ShieldsBadge(1, label, value, Badge.COLOR, (int) CACHE_SECONDS.toSeconds()));
	}

	/**
	 * shields.io's endpoint schema. {@code cacheSeconds} asks shields.io to keep it as
	 * long as this site lets anyone cache it.
	 */
	record ShieldsBadge(int schemaVersion, String label, String message, String color, int cacheSeconds) {
	}

	record PublicInstalls(long installs, List<ExtensionInstalls> extensions) {
	}

	record ExtensionInstalls(long id, String name, long installs) {
	}

}
