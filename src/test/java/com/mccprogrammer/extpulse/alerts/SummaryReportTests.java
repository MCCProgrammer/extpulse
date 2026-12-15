package com.mccprogrammer.extpulse.alerts;

import java.net.URI;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;

import com.mccprogrammer.extpulse.alerts.AlertDetector.SummaryRow;
import com.mccprogrammer.extpulse.alerts.SummaryReport.BestDay;
import com.mccprogrammer.extpulse.alerts.SummaryReport.Milestone;
import com.mccprogrammer.extpulse.alerts.SummaryReport.NewReview;
import com.mccprogrammer.extpulse.store.Store;
import org.junit.jupiter.api.Test;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The weekly summary's wording and HTML, without a database: rows as the SQL returns
 * them, the template from the classpath.
 */
class SummaryReportTests {

	private static final LocalDate MONDAY = LocalDate.parse("2026-11-30");

	private static final ReportPeriod WEEK = ReportPeriod.week(MONDAY);

	private static final ReportPeriod NOVEMBER = ReportPeriod.month(YearMonth.of(2026, 11));

	private final SummaryMail mail = new SummaryMail(templates(),
			new AlertProperties("ExtPulse <alerts@example.com>", List.of(), 5, URI.create("https://extpulse.example")));

	@Test
	void aWeekAcrossTwoMonthsNamesBoth() {
		SummaryReport report = SummaryReport.of(WEEK, List.of(List.of(row(1, "A", 100L, 90L, 85L))), List.of(), null);

		assertThat(report.period().name()).isEqualTo("30 Nov–6 Dec");
		assertThat(report.title()).isEqualTo("+10 installs last week (+11.1%) · 30 Nov–6 Dec");
	}

	@Test
	void roundNumbersAreHundredsThenThousandsThenTensOfThousands() {
		assertThat(SummaryReport.nextRoundNumber(11)).isEqualTo(100);
		assertThat(SummaryReport.nextRoundNumber(767)).isEqualTo(800);
		assertThat(SummaryReport.nextRoundNumber(1_994)).isEqualTo(2_000);
		assertThat(SummaryReport.nextRoundNumber(21_905)).isEqualTo(22_000);
		assertThat(SummaryReport.nextRoundNumber(100_000)).isEqualTo(110_000);
	}

	@Test
	void anEtaReadsLikeAPerson() {
		assertThat(new Milestone("A", 2_000, 6, 1).eta()).isEqualTo("about a day");
		assertThat(new Milestone("A", 2_000, 60, 4).eta()).isEqualTo("about 4 days");
		assertThat(new Milestone("A", 2_000, 100, 8).eta()).isEqualTo("about a week");
		assertThat(new Milestone("A", 2_000, 300, 21).eta()).isEqualTo("about 3 weeks");
	}

	@Test
	void onlyTheNearestThreeRoundNumbersWithinAMonthAreComingUp() {
		SummaryReport report = SummaryReport.of(WEEK,
				List.of(List.of(row(1, "Far", 3_741L, 3_697L, null)), List.of(row(2, "Day", 1_994L, 1_936L, null)),
						List.of(row(3, "Week", 767L, 731L, null)), List.of(row(4, "Days", 21_905L, 21_730L, null)),
						List.of(row(5, "Month", 3_741L, 3_654L, null)), List.of(row(6, "Flat", 11L, 11L, null))),
				List.of(), null);

		assertThat(report.milestones()).extracting(Milestone::displayName).containsExactly("Day", "Days", "Week");
	}

	@Test
	void theWeekBeforeIsComparedInWordsAndColours() {
		assertThat(SummaryMail.comparison(400, null, "the week before")).isNull();
		assertThat(SummaryMail.comparison(400, 357L, "the week before").text())
			.isEqualTo("▲ 12% more than the week before (+357)");
		assertThat(SummaryMail.comparison(300, 400L, "the week before").text())
			.isEqualTo("▼ 25% less than the week before (+400)");
		assertThat(SummaryMail.comparison(401, 400L, "the week before").text())
			.isEqualTo("About the same as the week before (+400)");
		assertThat(SummaryMail.comparison(400, 400L, "the week before").text())
			.isEqualTo("Same as the week before (+400)");
		assertThat(SummaryMail.comparison(5, 0L, "the week before").text()).isEqualTo("▲ Up from the week before (+0)");
		assertThat(SummaryMail.comparison(-3, 0L, "the week before").text())
			.isEqualTo("▼ Down from the week before (+0)");
		assertThat(SummaryMail.comparison(-3, 0L, "the week before").color()).isEqualTo("#b42828");
	}

	@Test
	void aLossAndAQuietWeekShowNoBarAndManyReviewsAreCut() {
		List<NewReview> reviews = new ArrayList<>();
		for (int i = 1; i <= 7; i++) {
			reviews.add(new NewReview("Up", Store.OPEN_VSX, 5, "Great ".repeat(60), "reader" + i));
		}
		reviews.add(new NewReview("Up", Store.OPEN_VSX, 4, null, "quiet"));
		SummaryReport report = SummaryReport.of(WEEK, List.of(List.of(row(1, "Up", 500L, 400L, 350L)),
				List.of(row(2, "Down", 90L, 95L, 95L)), List.of(row(3, "Flat", 11L, 11L, 11L))), reviews, null);

		String html = this.mail.html(report);

		assertThat(report.text()).contains("Down: -5, 90 in total", "8 new reviews, the lowest 4★.");
		assertThat(html).contains("Up led with +100. 8 new reviews", "-5", "▼ 5 fewer", "same as before",
				"and 3 more in the inbox", "https://extpulse.example/app/reviews", "…”");
		// One bar: Up's. Down lost installs and Flat gained none.
		assertThat(html.split("background:#2a78d6", -1)).hasSize(2);
		assertThat(html).doesNotContain("reader6", "quiet");
	}

	@Test
	void aMonthIsNamedAndComparedWithTheMonthBefore() {
		assertThat(NOVEMBER.first()).isEqualTo(LocalDate.parse("2026-11-01"));
		assertThat(NOVEMBER.last()).isEqualTo(LocalDate.parse("2026-11-30"));
		assertThat(NOVEMBER.days()).isEqualTo(30);
		assertThat(NOVEMBER.fullName()).isEqualTo("November 2026");
		assertThat(NOVEMBER.when()).isEqualTo("in November");
		assertThat(NOVEMBER.before()).isEqualTo("October");
		assertThat(NOVEMBER.dedupKey()).isEqualTo("monthly:2026-11");
		assertThat(NOVEMBER.previous()).isEqualTo(ReportPeriod.month(YearMonth.of(2026, 10)));
		assertThat(ReportPeriod.month(YearMonth.of(2027, 1)).before()).isEqualTo("December");
		assertThat(WEEK.previous()).isEqualTo(ReportPeriod.week(MONDAY.minusWeeks(1)));
		assertThat(WEEK.dedupKey()).isEqualTo("summary:2026-11-30");
	}

	@Test
	void theMonthlyReportGivesTheBestDayAndPacesItsMilestonesOverTheMonth() {
		// 60 in 30 days: 2 a day, so 100 is 10 days away and 2,000 is 50.
		SummaryReport report = SummaryReport.of(NOVEMBER,
				List.of(List.of(row(1, "Small", 80L, 20L, 10L)), List.of(row(2, "Big", 1_900L, 1_840L, 1_800L))),
				List.of(), new BestDay(LocalDate.parse("2026-11-17"), 40));

		assertThat(report.title()).isEqualTo("+120 installs in November (+6.5%)");
		assertThat(report.milestones()).extracting(Milestone::displayName, Milestone::days)
			.containsExactly(org.assertj.core.groups.Tuple.tuple("Small", 10L));
		assertThat(report.text()).isEqualTo("""
				Small: +60, 80 in total
				Big: +60, 1,900 in total

				1,980 installs in total; October: +50.
				Best day: Tuesday 17 Nov, +40.
				Coming up: Small 100 in about a week.
				No new reviews.""");
		assertThat(this.mail.html(report))
			.contains("Monthly report", "November 2026", "in November", "Best day: <b>Tuesday 17 Nov, +40</b>",
					"▲ 140% more than October (+50)", "No new reviews in November.", "on the 1st of every month")
			.doesNotContain("last week", "Weekly report");
	}

	@Test
	void aBestDayWithoutAGainIsLeftOut() {
		SummaryReport report = SummaryReport.of(NOVEMBER, List.of(List.of(row(1, "Flat", 11L, 11L, null))), List.of(),
				new BestDay(LocalDate.parse("2026-11-03"), 0));

		assertThat(report.bestDay()).isNull();
		assertThat(report.text()).doesNotContain("Best day");
	}

	private static SummaryRow row(long extension, String name, Long end, Long start, Long before) {
		return new SummaryRow(1, extension, name, Store.VS_MARKETPLACE, end, start, before);
	}

	private static SpringTemplateEngine templates() {
		ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
		resolver.setPrefix("templates/");
		resolver.setSuffix(".html");
		SpringTemplateEngine engine = new SpringTemplateEngine();
		engine.setTemplateResolver(resolver);
		return engine;
	}

}
