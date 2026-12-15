package com.mccprogrammer.extpulse.alerts;

import java.math.BigDecimal;
import java.util.Locale;

import com.mccprogrammer.extpulse.alerts.SummaryReport.ExtensionPeriod;
import com.mccprogrammer.extpulse.alerts.SummaryReport.Milestone;
import com.mccprogrammer.extpulse.alerts.SummaryReport.NewReview;
import com.mccprogrammer.extpulse.alerts.SummaryReport.StoreGain;

import org.springframework.stereotype.Component;
import org.thymeleaf.ITemplateEngine;
import org.thymeleaf.context.Context;

/**
 * A weekly or monthly summary as an HTML email (templates/mail/summary.html): the
 * period's gain up top, a bar per extension, the round numbers coming up and the new
 * reviews. Everything is worded here, so the template only places it; Thymeleaf escapes
 * it, review text included.
 */
@Component
class SummaryMail {

	/** Reviews shown in full; the rest are counted, with a link to the inbox. */
	static final int MAX_REVIEWS = 5;

	private static final int MAX_REVIEW_TEXT = 240;

	private static final String GOOD = "#006300";

	private static final String BAD = "#b42828";

	private static final String MUTED = "#6f6d68";

	private final ITemplateEngine templates;

	private final AlertProperties properties;

	SummaryMail(ITemplateEngine templates, AlertProperties properties) {
		this.templates = templates;
		this.properties = properties;
	}

	String html(SummaryReport report) {
		Context context = new Context(Locale.ENGLISH);
		context.setVariable("title", report.title());
		context.setVariable("preheader", preheader(report));
		ReportPeriod period = report.period();
		context.setVariable("report", period.monthly() ? "Monthly report" : "Weekly report");
		context.setVariable("dates", period.fullName());
		context.setVariable("when", period.when());
		context.setVariable("bestDay", (report.bestDay() != null) ? report.bestDay().text() : null);
		context.setVariable("noReviews", "No new reviews " + (period.monthly() ? period.when() : "this week") + ".");
		context.setVariable("why",
				period.monthly()
						? "You get this on the 1st of every month because of a monthly summary alert in ExtPulse."
						: "You get this every Monday because of a weekly summary alert in ExtPulse.");
		context.setVariable("gain", AlertDetector.signed(report.gain()));
		context.setVariable("gainColor", color(report.gain()));
		BigDecimal percent = report.percent();
		context.setVariable("percent", (percent != null) ? SummaryReport.signedPercent(percent) : null);
		context.setVariable("comparison", comparison(report.gain(), report.previousGain(), period.before()));
		context.setVariable("installs", SummaryReport.format(report.installs()));
		long biggest = report.extensions().stream().mapToLong(ExtensionPeriod::gain).max().orElse(0);
		context.setVariable("rows", report.extensions().stream().map((week) -> Row.of(week, biggest)).toList());
		context.setVariable("milestones", report.milestones().stream().map(MilestoneLine::of).toList());
		context.setVariable("reviews", report.reviews().stream().limit(MAX_REVIEWS).map(ReviewLine::of).toList());
		context.setVariable("moreReviews", Math.max(0, report.reviews().size() - MAX_REVIEWS));
		context.setVariable("dashboardUrl", this.properties.appUrl().resolve("/app").toString());
		context.setVariable("reviewsUrl", this.properties.appUrl().resolve("/app/reviews").toString());
		context.setVariable("alertsUrl", this.properties.appUrl().resolve("/app/alerts").toString());
		return this.templates.process("mail/summary", context);
	}

	/** The line mail clients show next to the subject. */
	private static String preheader(SummaryReport report) {
		String lead = report.extensions()
			.stream()
			.filter((week) -> week.gain() > 0)
			.findFirst()
			.map((week) -> week.displayName() + " led with " + AlertDetector.signed(week.gain()) + ". ")
			.orElse("");
		return lead + report.reviewsLine();
	}

	/**
	 * "▲ 12% more than the week before (+357)", "▼ 5% less than October (+1,520)", or
	 * null without numbers that far back.
	 * @param period the period before, as words: "the week before", "October"
	 */
	static Comparison comparison(long gain, Long previous, String period) {
		if (previous == null) {
			return null;
		}
		String before = " " + period + " (" + AlertDetector.signed(previous) + ")";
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

		static Row of(ExtensionPeriod week, long biggest) {
			String stores = (week.stores().size() > 1)
					? String.join(" · ", week.stores().stream().map(Row::storeGain).toList()) : null;
			String change = null;
			String changeColor = MUTED;
			if (week.previousGain() != null) {
				long difference = week.gain() - week.previousGain();
				change = (difference == 0) ? "same as before"
						: ((difference > 0) ? "▲ " + SummaryReport.format(difference) + " more"
								: "▼ " + SummaryReport.format(-difference) + " fewer");
				changeColor = color(difference);
			}
			// A gain shows at least a sliver of bar; none or a loss shows none.
			int bar = (week.gain() > 0 && biggest > 0) ? (int) Math.max(2, Math.round(week.gain() * 100.0 / biggest))
					: 0;
			return new Row(week.displayName(), SummaryReport.format(week.installs()) + " installs",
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
			return new MilestoneLine(milestone.displayName(), SummaryReport.format(milestone.target()),
					SummaryReport.format(milestone.toGo()) + " to go", milestone.eta());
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
