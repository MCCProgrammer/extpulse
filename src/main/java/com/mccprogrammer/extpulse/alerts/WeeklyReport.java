package com.mccprogrammer.extpulse.alerts;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import com.mccprogrammer.extpulse.alerts.AlertDetector.WeekRow;
import com.mccprogrammer.extpulse.store.Store;

/**
 * One rule's weekly summary: each extension's gain last week (in total and per store),
 * the week before's for comparison, the round numbers coming up and the reviews first
 * seen that week. Words itself as plain text here; {@link WeeklySummaryMail} draws the
 * HTML email from the same numbers.
 */
record WeeklyReport(LocalDate monday, LocalDate sunday, List<ExtensionWeek> extensions, List<NewReview> reviews) {

	/** At most this many "coming up" round numbers, the nearest first. */
	static final int MAX_MILESTONES = 3;

	/** A round number further away than this, at last week's pace, isn't news yet. */
	static final int MILESTONE_HORIZON_DAYS = 30;

	private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d", Locale.ENGLISH);

	private static final DateTimeFormatter DAY_MONTH = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);

	/** The extensions from their listings' rows, the biggest gain first. */
	static WeeklyReport of(LocalDate monday, List<List<WeekRow>> listingsPerExtension, List<NewReview> reviews) {
		List<ExtensionWeek> weeks = new ArrayList<>(listingsPerExtension.stream().map(ExtensionWeek::of).toList());
		weeks.sort(Comparator.comparingLong(ExtensionWeek::gain).reversed());
		return new WeeklyReport(monday, monday.plusDays(6), List.copyOf(weeks), List.copyOf(reviews));
	}

	long gain() {
		return this.extensions.stream().mapToLong(ExtensionWeek::gain).sum();
	}

	long installs() {
		return this.extensions.stream().mapToLong(ExtensionWeek::installs).sum();
	}

	/** The week before's gain, or null when no listing has numbers that far back. */
	Long previousGain() {
		List<Long> known = this.extensions.stream().map(ExtensionWeek::previousGain).filter(Objects::nonNull).toList();
		return known.isEmpty() ? null : known.stream().mapToLong(Long::longValue).sum();
	}

	/** The gain as a percentage of the installs at the start of the week, or null. */
	BigDecimal percent() {
		long start = this.extensions.stream().mapToLong(ExtensionWeek::startOfKnownGains).sum();
		return (start > 0) ? BigDecimal.valueOf(gain() * 100.0 / start).setScale(1, RoundingMode.HALF_UP) : null;
	}

	/** "7–13 Dec", or "30 Nov–6 Dec" across two months. */
	String dates() {
		boolean sameMonth = this.monday.getMonth() == this.sunday.getMonth();
		return (sameMonth ? this.monday.format(DAY) : this.monday.format(DAY_MONTH)) + "–"
				+ this.sunday.format(DAY_MONTH);
	}

	String title() {
		BigDecimal percent = percent();
		return "%s installs last week%s · %s".formatted(AlertDetector.signed(gain()),
				(percent != null) ? " (" + signedPercent(percent) + ")" : "", dates());
	}

	/**
	 * The round numbers that each extension should pass within
	 * {@link #MILESTONE_HORIZON_DAYS} at last week's pace, the nearest first.
	 */
	List<Milestone> milestones() {
		return this.extensions.stream().filter((week) -> week.gain() > 0).map((week) -> {
			long target = nextRoundNumber(week.installs());
			long toGo = target - week.installs();
			long days = (long) Math.ceil(toGo * 7.0 / week.gain());
			return new Milestone(week.displayName(), target, toGo, days);
		})
			.filter((milestone) -> milestone.days() <= MILESTONE_HORIZON_DAYS)
			.sorted(Comparator.comparingLong(Milestone::days).thenComparing(Milestone::displayName))
			.limit(MAX_MILESTONES)
			.toList();
	}

	/** The plain-text summary, for Discord and for mail clients that show text only. */
	String text() {
		StringBuilder text = new StringBuilder();
		for (ExtensionWeek week : this.extensions) {
			text.append(week.line()).append('\n');
		}
		text.append('\n').append(format(installs())).append(" installs in total");
		Long previous = previousGain();
		if (previous != null) {
			text.append("; the week before: ").append(AlertDetector.signed(previous));
		}
		text.append(".\n");
		List<Milestone> milestones = milestones();
		if (!milestones.isEmpty()) {
			text.append("Coming up: ")
				.append(String.join("; ",
						milestones.stream()
							.map((milestone) -> "%s %s in %s".formatted(milestone.displayName(),
									format(milestone.target()), milestone.eta()))
							.toList()))
				.append(".\n");
		}
		text.append(reviewsLine());
		return text.toString();
	}

	String reviewsLine() {
		if (this.reviews.isEmpty()) {
			return "No new reviews.";
		}
		int lowest = this.reviews.stream().mapToInt(NewReview::rating).min().orElseThrow();
		return "%d new review%s, the lowest %d★.".formatted(this.reviews.size(), (this.reviews.size() == 1) ? "" : "s",
				lowest);
	}

	/**
	 * The next round number above {@code installs}: hundreds below 1,000, then thousands.
	 */
	static long nextRoundNumber(long installs) {
		long step = roundStep(installs);
		return (installs / step + 1) * step;
	}

	/** The highest round number at or below {@code installs}; 0 below 100. */
	static long roundNumberAtOrBelow(long installs) {
		long step = roundStep(installs);
		return installs / step * step;
	}

	// Round numbers: every 100 up to 1,000, every 1,000 up to 100,000, then every 10,000.
	// The stats package's Forecast uses the same steps.
	private static long roundStep(long installs) {
		return (installs < 1_000) ? 100 : (installs < 100_000) ? 1_000 : 10_000;
	}

	static String format(long value) {
		return NumberFormat.getIntegerInstance(Locale.ENGLISH).format(value);
	}

	static String signedPercent(BigDecimal percent) {
		return ((percent.signum() >= 0) ? "+" : "") + percent.toPlainString() + "%";
	}

	/** One listing's gain last week. */
	record StoreGain(Store store, long gain) {
	}

	/**
	 * An extension's week, from its listings' rows. A listing without numbers at the
	 * start of a week adds nothing to that week's gain.
	 */
	record ExtensionWeek(String displayName, long installs, long gain, long startOfKnownGains, Long previousGain,
			List<StoreGain> stores) {

		static ExtensionWeek of(List<WeekRow> listings) {
			long installs = 0;
			long gain = 0;
			long start = 0;
			Long previous = null;
			List<StoreGain> stores = new ArrayList<>();
			// Store order (Marketplace first), as everywhere else; SQL sorts the names as
			// text.
			List<WeekRow> sorted = listings.stream().sorted(Comparator.comparing(WeekRow::store)).toList();
			for (WeekRow listing : sorted) {
				installs += (listing.installsEnd() != null) ? listing.installsEnd() : 0;
				if (listing.installsEnd() != null && listing.installsStart() != null) {
					long listingGain = listing.installsEnd() - listing.installsStart();
					gain += listingGain;
					start += listing.installsStart();
					stores.add(new StoreGain(listing.store(), listingGain));
				}
				if (listing.installsStart() != null && listing.installsBefore() != null) {
					previous = ((previous != null) ? previous : 0) + listing.installsStart() - listing.installsBefore();
				}
			}
			return new ExtensionWeek(listings.getFirst().displayName(), installs, gain, start, previous,
					List.copyOf(stores));
		}

		String line() {
			String byStore = (this.stores.size() > 1) ? " (" + String.join(", ",
					this.stores.stream()
						.map((store) -> store.store().displayName() + " " + AlertDetector.signed(store.gain()))
						.toList())
					+ ")" : "";
			return "%s: %s%s, %s in total".formatted(this.displayName, AlertDetector.signed(this.gain), byStore,
					format(this.installs));
		}

	}

	/** A review first seen last week. */
	record NewReview(String displayName, Store store, int rating, String text, String author) {
	}

	/** A round number an extension should pass in {@code days} at last week's pace. */
	record Milestone(String displayName, long target, long toGo, long days) {

		/** "about a day", "about 4 days", "about a week", "about 3 weeks". */
		String eta() {
			if (this.days <= 1) {
				return "about a day";
			}
			if (this.days < 7) {
				return "about " + this.days + " days";
			}
			long weeks = Math.round(this.days / 7.0);
			return (weeks <= 1) ? "about a week" : "about " + weeks + " weeks";
		}

	}

}
