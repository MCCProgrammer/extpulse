package com.mccprogrammer.extpulse.stats;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;

import com.mccprogrammer.extpulse.stats.StatsService.Point;

/**
 * When an extension should reach a number of installs. A straight line is fitted (least
 * squares) to its installs over the last days; its slope is the pace, counted on from
 * today's installs.
 *
 * @param from the first day the line is fitted to
 * @param to the last day, whose installs the targets count from
 * @param installs the installs on {@code to}
 * @param perDay the line's slope: installs a day, to one decimal
 * @param fit how close the days are to the line, from 0 to 1 (R², two decimals): near 1
 * the extension grows at a steady pace and the dates are close
 * @param targets the next three round numbers, and the goal asked for, lowest first
 */
record Forecast(LocalDate from, LocalDate to, long installs, double perDay, double fit, List<Target> targets) {

	/** Fewer days than this say too little about a pace. */
	static final int MIN_DAYS = 14;

	/** The days the line is fitted to, at most. */
	static final int MAX_DAYS = 90;

	// Further than this, a date from today's pace means nothing.
	private static final long MAX_DAYS_AHEAD = 5 * 365;

	/**
	 * The forecast from daily points, oldest first; empty while there are fewer than
	 * {@link #MIN_DAYS}.
	 * @param goal a number of installs to forecast as well, or {@code null}
	 */
	static Optional<Forecast> of(List<Point> days, Long goal) {
		if (days.size() < MIN_DAYS) {
			return Optional.empty();
		}
		LocalDate first = days.getFirst().date();
		double n = days.size();
		double meanX = days.stream().mapToLong((day) -> ChronoUnit.DAYS.between(first, day.date())).sum() / n;
		double meanY = days.stream().mapToLong(Point::installs).sum() / n;
		double sxx = 0;
		double sxy = 0;
		double syy = 0;
		for (Point day : days) {
			double dx = ChronoUnit.DAYS.between(first, day.date()) - meanX;
			double dy = day.installs() - meanY;
			sxx += dx * dx;
			sxy += dx * dy;
			syy += dy * dy;
		}
		double slope = sxy / sxx;
		// A flat line fits flat numbers perfectly.
		double fit = (syy == 0) ? 1 : (sxy * sxy) / (sxx * syy);
		Point last = days.getLast();
		double perDay = Math.round(slope * 10) / 10.0;
		return Optional.of(new Forecast(first, last.date(), last.installs(), perDay, Math.round(fit * 100) / 100.0,
				targets(last, slope, goal)));
	}

	private static List<Target> targets(Point last, double slope, Long goal) {
		TreeSet<Long> numbers = new TreeSet<>();
		long next = last.installs();
		for (int i = 0; i < 3; i++) {
			next = nextRoundNumber(next);
			numbers.add(next);
		}
		if (goal != null && goal > last.installs()) {
			numbers.add(goal);
		}
		List<Target> targets = new ArrayList<>();
		for (long number : numbers) {
			long toGo = number - last.installs();
			Long days = (slope > 0) ? (long) Math.ceil(toGo / slope) : null;
			boolean reachable = days != null && days <= MAX_DAYS_AHEAD;
			targets.add(new Target(number, toGo, reachable ? days : null, reachable ? last.date().plusDays(days) : null,
					goal != null && number == goal));
		}
		return targets;
	}

	/**
	 * The next round number above {@code installs}: every 100 up to 1,000, every 1,000 up
	 * to 100,000, then every 10,000 (the alerts' milestones use the same steps).
	 */
	static long nextRoundNumber(long installs) {
		long step = (installs < 1_000) ? 100 : (installs < 100_000) ? 1_000 : 10_000;
		return (installs / step + 1) * step;
	}

	/**
	 * "steady", "fairly steady" or "uneven", from {@link #fit}. Public, like
	 * {@link Target#eta()}, for the page's template.
	 */
	public String pace() {
		if (this.fit >= 0.95) {
			return "steady";
		}
		return (this.fit >= 0.8) ? "fairly steady" : "uneven";
	}

	/**
	 * @param days days from the forecast's last day, or {@code null} when it isn't
	 * reached at this pace within five years
	 * @param date the day it should be reached, or {@code null} likewise
	 * @param goal whether this is the goal asked for
	 */
	record Target(long installs, long toGo, Long days, LocalDate date, boolean goal) {

		/**
		 * "in about 3 days", "in about 5 weeks", "in about 4 months", "in about 2 years".
		 */
		public String eta() {
			if (this.days == null) {
				return "not at this pace";
			}
			if (this.days <= 1) {
				return "in about a day";
			}
			if (this.days < 14) {
				return "in about " + this.days + " days";
			}
			if (this.days < 70) {
				return "in about " + Math.round(this.days / 7.0) + " weeks";
			}
			if (this.days < 730) {
				return "in about " + Math.round(this.days / 30.4) + " months";
			}
			return "in about " + Math.round(this.days / 365.0) + " years";
		}

	}

}
