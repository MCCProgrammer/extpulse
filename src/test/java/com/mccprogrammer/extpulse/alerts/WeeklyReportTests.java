package com.mccprogrammer.extpulse.alerts;

import java.net.URI;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import com.mccprogrammer.extpulse.alerts.AlertDetector.WeekRow;
import com.mccprogrammer.extpulse.alerts.WeeklyReport.Milestone;
import com.mccprogrammer.extpulse.alerts.WeeklyReport.NewReview;
import com.mccprogrammer.extpulse.store.Store;
import org.junit.jupiter.api.Test;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The weekly summary's wording and HTML, without a database: rows as the SQL returns
 * them, the template from the classpath.
 */
class WeeklyReportTests {

	private static final LocalDate MONDAY = LocalDate.parse("2026-11-30");

	private final WeeklySummaryMail mail = new WeeklySummaryMail(templates(),
			new AlertProperties("ExtPulse <alerts@example.com>", List.of(), 5, URI.create("https://extpulse.example")));

	@Test
	void aWeekAcrossTwoMonthsNamesBoth() {
		WeeklyReport report = WeeklyReport.of(MONDAY, List.of(List.of(row(1, "A", 100L, 90L, 85L))), List.of());

		assertThat(report.dates()).isEqualTo("30 Nov–6 Dec");
		assertThat(report.title()).isEqualTo("+10 installs last week (+11.1%) · 30 Nov–6 Dec");
	}

	@Test
	void roundNumbersAreHundredsThenThousandsThenTensOfThousands() {
		assertThat(WeeklyReport.nextRoundNumber(11)).isEqualTo(100);
		assertThat(WeeklyReport.nextRoundNumber(767)).isEqualTo(800);
		assertThat(WeeklyReport.nextRoundNumber(1_994)).isEqualTo(2_000);
		assertThat(WeeklyReport.nextRoundNumber(21_905)).isEqualTo(22_000);
		assertThat(WeeklyReport.nextRoundNumber(100_000)).isEqualTo(110_000);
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
		WeeklyReport report = WeeklyReport.of(MONDAY,
				List.of(List.of(row(1, "Far", 3_741L, 3_697L, null)), List.of(row(2, "Day", 1_994L, 1_936L, null)),
						List.of(row(3, "Week", 767L, 731L, null)), List.of(row(4, "Days", 21_905L, 21_730L, null)),
						List.of(row(5, "Month", 3_741L, 3_654L, null)), List.of(row(6, "Flat", 11L, 11L, null))),
				List.of());

		assertThat(report.milestones()).extracting(Milestone::displayName).containsExactly("Day", "Days", "Week");
	}

	@Test
	void theWeekBeforeIsComparedInWordsAndColours() {
		assertThat(WeeklySummaryMail.comparison(400, null)).isNull();
		assertThat(WeeklySummaryMail.comparison(400, 357L).text()).isEqualTo("▲ 12% more than the week before (+357)");
		assertThat(WeeklySummaryMail.comparison(300, 400L).text()).isEqualTo("▼ 25% less than the week before (+400)");
		assertThat(WeeklySummaryMail.comparison(401, 400L).text())
			.isEqualTo("About the same as the week before (+400)");
		assertThat(WeeklySummaryMail.comparison(400, 400L).text()).isEqualTo("Same as the week before (+400)");
		assertThat(WeeklySummaryMail.comparison(5, 0L).text()).isEqualTo("▲ Up from the week before (+0)");
		assertThat(WeeklySummaryMail.comparison(-3, 0L).text()).isEqualTo("▼ Down from the week before (+0)");
		assertThat(WeeklySummaryMail.comparison(-3, 0L).color()).isEqualTo("#b42828");
	}

	@Test
	void aLossAndAQuietWeekShowNoBarAndManyReviewsAreCut() {
		List<NewReview> reviews = new ArrayList<>();
		for (int i = 1; i <= 7; i++) {
			reviews.add(new NewReview("Up", Store.OPEN_VSX, 5, "Great ".repeat(60), "reader" + i));
		}
		reviews.add(new NewReview("Up", Store.OPEN_VSX, 4, null, "quiet"));
		WeeklyReport report = WeeklyReport.of(MONDAY, List.of(List.of(row(1, "Up", 500L, 400L, 350L)),
				List.of(row(2, "Down", 90L, 95L, 95L)), List.of(row(3, "Flat", 11L, 11L, 11L))), reviews);

		String html = this.mail.html(report);

		assertThat(report.text()).contains("Down: -5, 90 in total", "8 new reviews, the lowest 4★.");
		assertThat(html).contains("Up led with +100. 8 new reviews", "-5", "▼ 5 fewer", "same as before",
				"and 3 more in the inbox", "https://extpulse.example/app/reviews", "…”");
		// One bar: Up's. Down lost installs and Flat gained none.
		assertThat(html.split("background:#2a78d6", -1)).hasSize(2);
		assertThat(html).doesNotContain("reader6", "quiet");
	}

	private static WeekRow row(long extension, String name, Long end, Long start, Long before) {
		return new WeekRow(1, extension, name, Store.VS_MARKETPLACE, end, start, before);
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
