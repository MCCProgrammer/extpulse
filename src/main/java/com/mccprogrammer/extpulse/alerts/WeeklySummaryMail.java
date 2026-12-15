package com.mccprogrammer.extpulse.alerts;

import java.math.BigDecimal;
import java.util.Locale;

import com.mccprogrammer.extpulse.alerts.WeeklyReport.ExtensionWeek;
import com.mccprogrammer.extpulse.alerts.WeeklyReport.Milestone;
import com.mccprogrammer.extpulse.alerts.WeeklyReport.NewReview;
import com.mccprogrammer.extpulse.alerts.WeeklyReport.StoreGain;

import org.springframework.stereotype.Component;
import org.thymeleaf.ITemplateEngine;
import org.thymeleaf.context.Context;

/**
 * The weekly summary as an HTML email (templates/mail/weekly-summary.html): the week's
 * gain up top, a bar per extension, the round numbers coming up and the new reviews.
 * Everything is worded here, so the template only places it; Thymeleaf escapes it, review
 * text included.
 */
@Component
class WeeklySummaryMail {

	/** Reviews shown in full; the rest are counted, with a link to the inbox. */
	static final int MAX_REVIEWS = 5;

	private static final int MAX_REVIEW_TEXT = 240;

	private static final String GOOD = "#006300";

	private static final String BAD = "#b42828";

	private static final String MUTED = "#6f6d68";

	private final ITemplateEngine templates;

	private final AlertProperties properties;

	WeeklySummaryMail(ITemplateEngine templates, AlertProperties properties) {
		this.templates = templates;
		this.properties = properties;
	}

	String html(WeeklyReport report) {
		Context context = new Context(Locale.ENGLISH);
		context.setVariable("title", report.title());
		context.setVariable("preheader", preheader(report));
		context.setVariable("dates", report.dates() + " " + report.sunday().getYear());
		context.setVariable("gain", AlertDetector.signed(report.gain()));
		context.setVariable("gainColor", color(report.gain()));
		BigDecimal percent = report.percent();
		context.setVariable("percent", (percent != null) ? WeeklyReport.signedPercent(percent) : null);
		context.setVariable("comparison", comparison(report.gain(), report.previousGain()));
		context.setVariable("installs", WeeklyReport.format(report.installs()));
		long biggest = report.extensions().stream().mapToLong(ExtensionWeek::gain).max().orElse(0);
		context.setVariable("rows", report.extensions().stream().map((week) -> Row.of(week, biggest)).toList());
		context.setVariable("milestones", report.milestones().stream().map(MilestoneLine::of).toList());
		context.setVariable("reviews", report.reviews().stream().limit(MAX_REVIEWS).map(ReviewLine::of).toList());
		context.setVariable("moreReviews", Math.max(0, report.reviews().size() - MAX_REVIEWS));
		context.setVariable("dashboardUrl", this.properties.appUrl().resolve("/app").toString());
		context.setVariable("reviewsUrl", this.properties.appUrl().resolve("/app/reviews").toString());
		context.setVariable("alertsUrl", this.properties.appUrl().resolve("/app/alerts").toString());
		return this.templates.process("mail/weekly-summary", context);
	}

	/** The line mail clients show next to the subject. */
	private static String preheader(WeeklyReport report) {
		String lead = report.extensions()
			.stream()
			.filter((week) -> week.gain() > 0)
			.findFirst()
			.map((week) -> week.displayName() + " led with " + AlertDetector.signed(week.gain()) + ". ")
			.orElse("");
		return lead + report.reviewsLine();
	}

	/**
	 * "▲ 12% more than the week before (+357)", or null without numbers that far back.
	 */
	static Comparison comparison(long gain, Long previous) {
		if (previous == null) {
			return null;
		}
		String before = " the week before (" + AlertDetector.signed(previous) + ")";
		if (previous <= 0 || gain == previous) {
			String text = (gain == previous) ? "Same as" + before
					: ((gain > previous) ? "▲ Up from" : "▼ Down from") + before;
			return new Comparison(text, (gain == previous) ? MUTED : color(gain - previous));
		}
		long change = Math.round((gain - previous) * 100.0 / previous);
		if (change == 0) {
			return new Comparison("About the same as" + before, MUTED);
		}
		return (change > 0) ? new Comparison("▲ " + change + "% more than" + before, GOOD)
				: new Comparison("▼ " + (-change) + "% less than" + before, BAD);
	}

	static String color(long value) {
		return (value > 0) ? GOOD : (value < 0) ? BAD : MUTED;
	}

	record Comparison(String text, String color) {
	}

	/** One extension: its gain, a bar against the week's biggest gain, the stores. */
	record Row(String name, String installs, String gain, String gainColor, String stores, String change,
			String changeColor, int bar) {

		static Row of(ExtensionWeek week, long biggest) {
			String stores = (week.stores().size() > 1)
					? String.join(" · ", week.stores().stream().map(Row::storeGain).toList()) : null;
			String change = null;
			String changeColor = MUTED;
			if (week.previousGain() != null) {
				long difference = week.gain() - week.previousGain();
				change = (difference == 0) ? "same as before"
						: ((difference > 0) ? "▲ " + WeeklyReport.format(difference) + " more"
								: "▼ " + WeeklyReport.format(-difference) + " fewer");
				changeColor = color(difference);
			}
			// A gain shows at least a sliver of bar; none or a loss shows none.
			int bar = (week.gain() > 0 && biggest > 0) ? (int) Math.max(2, Math.round(week.gain() * 100.0 / biggest))
					: 0;
			return new Row(week.displayName(), WeeklyReport.format(week.installs()) + " installs",
					AlertDetector.signed(week.gain()), color(week.gain()), stores, change, changeColor, bar);
		}

		// Short names: a phone has little room on a line.
		private static String storeGain(StoreGain store) {
			String name = switch (store.store()) {
				case VS_MARKETPLACE -> "Marketplace";
				case OPEN_VSX -> "Open VSX";
				case CHROME_WEB_STORE -> "Chrome";
			};
			return name + " " + AlertDetector.signed(store.gain());
		}

	}

	record MilestoneLine(String name, String target, String toGo, String eta) {

		static MilestoneLine of(Milestone milestone) {
			return new MilestoneLine(milestone.displayName(), WeeklyReport.format(milestone.target()),
					WeeklyReport.format(milestone.toGo()) + " to go", milestone.eta());
		}

	}

	record ReviewLine(String stars, String starsColor, String where, String text, String author) {

		static ReviewLine of(NewReview review) {
			String text = review.text();
			if (text != null && text.length() > MAX_REVIEW_TEXT) {
				text = text.substring(0, MAX_REVIEW_TEXT - 1).stripTrailing() + "…";
			}
			return new ReviewLine("★".repeat(review.rating()) + "☆".repeat(5 - review.rating()),
					(review.rating() <= 2) ? BAD : "#b7791f",
					review.displayName() + " · " + review.store().displayName(),
					(text != null && !text.isBlank()) ? text : null, review.author());
		}

	}

}
