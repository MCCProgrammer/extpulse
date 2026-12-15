package com.mccprogrammer.extpulse.stats;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.IntToLongFunction;

import com.mccprogrammer.extpulse.stats.Forecast.Target;
import com.mccprogrammer.extpulse.stats.StatsService.Point;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The straight line and the dates it gives, without Spring or a database. */
class ForecastTests {

	private static final LocalDate TODAY = LocalDate.of(2026, 12, 15);

	@Test
	void fewerThanFourteenDaysGiveNoForecast() {
		assertThat(Forecast.of(days(13, (n) -> 1000 + 10L * n), null)).isEmpty();
		assertThat(Forecast.of(days(14, (n) -> 1000 + 10L * n), null)).isPresent();
	}

	@Test
	void aSteadyPaceGivesTheNextThreeRoundNumbersAndTheGoal() {
		Forecast forecast = Forecast.of(days(30, (n) -> 1000 + 10L * n), 5000L).orElseThrow();

		assertThat(forecast.installs()).isEqualTo(1290);
		assertThat(forecast.perDay()).isEqualTo(10.0);
		assertThat(forecast.fit()).isEqualTo(1.0);
		assertThat(forecast.pace()).isEqualTo("steady");
		assertThat(forecast.from()).isEqualTo(TODAY.minusDays(29));
		// Past 1,000 the round numbers are thousands.
		assertThat(forecast.targets()).extracting(Target::installs).containsExactly(2000L, 3000L, 4000L, 5000L);
		assertThat(forecast.targets()).extracting(Target::eta)
			.containsExactly("in about 2 months", "in about 6 months", "in about 9 months", "in about 12 months");
		assertThat(forecast.targets().getFirst().days()).isEqualTo(71);
		assertThat(forecast.targets().getFirst().date()).isEqualTo(TODAY.plusDays(71));
		assertThat(forecast.targets()).extracting(Target::goal).containsExactly(false, false, false, true);
	}

	@Test
	void aGoalThatIsARoundNumberIsMarkedAndOneAlreadyPassedIsLeftOut() {
		Forecast forecast = Forecast.of(days(30, (n) -> 1000 + 10L * n), 3000L).orElseThrow();
		assertThat(forecast.targets()).extracting(Target::installs).containsExactly(2000L, 3000L, 4000L);
		assertThat(forecast.targets()).extracting(Target::goal).containsExactly(false, true, false);

		assertThat(Forecast.of(days(30, (n) -> 1000 + 10L * n), 500L).orElseThrow().targets()).noneMatch(Target::goal);
	}

	@Test
	void noGrowthGivesNoDates() {
		Forecast flat = Forecast.of(days(20, (n) -> 700), null).orElseThrow();
		assertThat(flat.perDay()).isZero();
		assertThat(flat.fit()).isEqualTo(1.0);
		assertThat(flat.targets()).allSatisfy((target) -> {
			assertThat(target.days()).isNull();
			assertThat(target.date()).isNull();
			assertThat(target.eta()).isEqualTo("not at this pace");
		});

		Forecast falling = Forecast.of(days(20, (n) -> 700 - n), null).orElseThrow();
		assertThat(falling.perDay()).isEqualTo(-1.0);
		assertThat(falling.targets()).allMatch((target) -> target.date() == null);
	}

	@Test
	void anUnevenPaceSaysSo() {
		// Bursts every fifth day.
		Forecast forecast = Forecast.of(days(30, (n) -> 1000 + ((n % 5 == 0) ? 300L : 0) + n), null).orElseThrow();
		assertThat(forecast.fit()).isLessThan(0.8);
		assertThat(forecast.pace()).isEqualTo("uneven");

		Forecast mostly = Forecast.of(days(30, (n) -> 1000 + 10L * n + ((n % 2 == 0) ? 70 : 0)), null).orElseThrow();
		assertThat(mostly.pace()).isEqualTo("fairly steady");
	}

	@Test
	void numbersTooFarAwayGetNoDate() {
		// 0.1 a day: 1,000 more takes 10,000 days.
		Forecast slow = Forecast.of(days(100, (n) -> 2000 + n / 10), null).orElseThrow();
		assertThat(slow.targets()).allMatch((target) -> target.date() == null);
	}

	@Test
	void timesAreRoundedToWhatReadsWell() {
		Map<Long, String> etas = Map.of(5L, "in about 5 days", 20L, "in about 3 weeks", 100L, "in about 3 months", 800L,
				"in about 2 years");
		etas.forEach((days, eta) -> assertThat(new Target(1000, 10, days, TODAY.plusDays(days), false).eta())
			.isEqualTo(eta));
	}

	@Test
	void roundNumbersStepByHundredsThenThousandsThenTenThousands() {
		assertThat(Forecast.nextRoundNumber(0)).isEqualTo(100);
		assertThat(Forecast.nextRoundNumber(999)).isEqualTo(1000);
		assertThat(Forecast.nextRoundNumber(1000)).isEqualTo(2000);
		assertThat(Forecast.nextRoundNumber(99_999)).isEqualTo(100_000);
		assertThat(Forecast.nextRoundNumber(100_000)).isEqualTo(110_000);
	}

	/** {@code count} days ending today; day 0 is the oldest. */
	private static List<Point> days(int count, IntToLongFunction installs) {
		List<Point> days = new ArrayList<>();
		for (int n = 0; n < count; n++) {
			days.add(new Point(TODAY.minusDays(count - 1L - n), installs.applyAsLong(n), Map.of(), null));
		}
		return days;
	}

}
