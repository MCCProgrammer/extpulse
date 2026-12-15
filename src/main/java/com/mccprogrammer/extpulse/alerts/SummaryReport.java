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

import com.mccprogrammer.extpulse.alerts.AlertDetector.SummaryRow;
import com.mccprogrammer.extpulse.store.Store;

/**
 * One rule's weekly or monthly summary: each extension's gain in the period (in total and
 * per store), the period before's for comparison, the round numbers coming up, the
 * reviews first seen in the period and, for a month, its best day. Words itself as plain
 * text here; {@link SummaryMail} draws the HTML email from the same numbers.
 *
 * @param bestDay the day with the biggest gain across the extensions, or {@code null}
 */
record SummaryReport(ReportPeriod period, List<ExtensionPeriod> extensions, List<NewReview> reviews, BestDay bestDay) {

	/** At most this many "coming up" round numbers, the nearest first. */
	static final int MAX_MILESTONES = 3;

	/** A round number further away than this, at the period's pace, isn't news yet. */
	static final int MILESTONE_HORIZON_DAYS = 30;

	private static final DateTimeFormatter WEEKDAY = DateTimeFormatter.ofPattern("EEEE d MMM", Locale.ENGLISH);

	/** The extensions from their listings' rows, the biggest gain first. */
	static SummaryReport of(ReportPeriod period, List<List<SummaryRow>> listingsPerExtension, List<NewReview> reviews,
			BestDay bestDay) {
		List<ExtensionPeriod> extensions = new ArrayList<>(
				listingsPerExtension.stream().map(ExtensionPeriod::of).toList());
		extensions.sort(Comparator.comparingLong(ExtensionPeriod::gain).reversed());
		return new SummaryReport(period, List.copyOf(extensions), List.copyOf(reviews),
				(bestDay != null && bestDay.gain() > 0) ? bestDay : null);
	}

	long gain() {
		return this.extensions.stream().mapToLong(ExtensionPeriod::gain).sum();
	}

	long installs() {
		return this.extensions.stream().mapToLong(ExtensionPeriod::installs).sum();
	}

	/** The period before's gain, or null when no listing has numbers that far back. */
	Long previousGain() {
		List<Long> known = this.extensions.stream()
			.map(ExtensionPeriod::previousGain)
			.filter(Objects::nonNull)
			.toList();
		return known.isEmpty() ? null : known.stream().mapToLong(Long::longValue).sum();
	}

	/** The gain as a percentage of the installs at the start of the period, or null. */
	BigDecimal percent() {
		long start = this.extensions.stream().mapToLong(ExtensionPeriod::startOfKnownGains).sum();
		return (start > 0) ? BigDecimal.valueOf(gain() * 100.0 / start).setScale(1, RoundingMode.HALF_UP) : null;
	}

	/**
	 * "+400 installs last week (+1.3%) · 7–13 Dec", or "+1,650 installs in November
	 * (+5.4%)".
	 */
	String title() {
		BigDecimal percent = percent();
		return "%s installs %s%s%s".formatted(AlertDetector.signed(gain()), this.period.when(),
				(percent != null) ? " (" + signedPercent(percent) + ")" : "",
				this.period.monthly() ? "" : " · " + this.period.name());
	}

	/**
	 * The round numbers that each extension should pass within
	 * {@link #MILESTONE_HORIZON_DAYS} at the period's pace, the nearest first.
	 */
	List<Milestone> milestones() {
		return this.extensions.stream().filter((extension) -> extension.gain() > 0).map((extension) -> {
			long target = nextRoundNumber(extension.installs());
			long toGo = target - extension.installs();
			long days = (long) Math.ceil(toGo * (double) this.period.days() / extension.gain());
			return new Milestone(extension.displayName(), target, toGo, days);
		})
			.filter((milestone) -> milestone.days() <= MILESTONE_HORIZON_DAYS)
			.sorted(Comparator.comparingLong(Milestone::days).thenComparing(Milestone::displayName))
			.limit(MAX_MILESTONES)
			.toList();
	}

	/** The plain-text summary, for Discord and for mail clients that show text only. */
	String text() {
		StringBuilder text = new StringBuilder();
		for (ExtensionPeriod extension : this.extensions) {
			text.append(extension.line()).append('\n');
		}
		text.append('\n').append(format(installs())).append(" installs in total");
		Long previous = previousGain();
		if (previous != null) {
			text.append("; ").append(this.period.before()).append(": ").append(AlertDetector.signed(previous));
		}
		text.append(".\n");
		if (this.bestDay != null) {
			text.append("Best day: ").append(this.bestDay.text()).append(".\n");
		}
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

	/** One listing's gain in the period. */
	record StoreGain(Store store, long gain) {
	}

	/**
	 * An extension's period, from its listings' rows. A listing without numbers at the
	 * start of a period adds nothing to that period's gain.
	 */
	record ExtensionPeriod(String displayName, long installs, long gain, long startOfKnownGains, Long previousGain,
			List<StoreGain> stores) {

		static ExtensionPeriod of(List<SummaryRow> listings) {
			long installs = 0;
			long gain = 0;
			long start = 0;
			Long previous = null;
			List<StoreGain> stores = new ArrayList<>();
			// Store order (Marketplace first), as everywhere else; SQL sorts the names as
			// text.
			List<SummaryRow> sorted = listings.stream().sorted(Comparator.comparing(SummaryRow::store)).toList();
			for (SummaryRow listing : sorted) {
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
			return new ExtensionPeriod(listings.getFirst().displayName(), installs, gain, start, previous,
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

	/** A review first seen in the period. */
	record NewReview(String displayName, Store store, int rating, String text, String author) {
	}

	/** A round number an extension should pass in {@code days} at the period's pace. */
	/** The day with the biggest gain across the extensions. */
	record BestDay(LocalDate day, long gain) {

		/** "Tuesday 18 Nov, +142". */
		String text() {
			return this.day.format(WEEKDAY) + ", " + AlertDetector.signed(this.gain);
		}

	}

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
