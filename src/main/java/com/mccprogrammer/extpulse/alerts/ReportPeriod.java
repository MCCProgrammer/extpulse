package com.mccprogrammer.extpulse.alerts;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Locale;

/**
 * The days a summary is about, and the words that change with them: an ISO week (Monday
 * to Sunday) or a calendar month.
 */
record ReportPeriod(boolean monthly, LocalDate first, LocalDate last) {

	private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d", Locale.ENGLISH);

	private static final DateTimeFormatter DAY_MONTH = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);

	private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMMM", Locale.ENGLISH);

	static ReportPeriod week(LocalDate monday) {
		return new ReportPeriod(false, monday, monday.plusDays(6));
	}

	static ReportPeriod month(YearMonth month) {
		return new ReportPeriod(true, month.atDay(1), month.atEndOfMonth());
	}

	/** The period before, which this one is compared with. */
	ReportPeriod previous() {
		return this.monthly ? month(YearMonth.from(this.first).minusMonths(1)) : week(this.first.minusWeeks(1));
	}

	long days() {
		return ChronoUnit.DAYS.between(this.first, this.last) + 1;
	}

	/** "7–13 Dec", "30 Nov–6 Dec" across two months, or "November". */
	String name() {
		if (this.monthly) {
			return this.first.format(MONTH);
		}
		boolean sameMonth = this.first.getMonth() == this.last.getMonth();
		return (sameMonth ? this.first.format(DAY) : this.first.format(DAY_MONTH)) + "–" + this.last.format(DAY_MONTH);
	}

	/** The name with its year: "7–13 Dec 2026", "November 2026". */
	String fullName() {
		return name() + " " + this.last.getYear();
	}

	/** "last week" or "in November". */
	String when() {
		return this.monthly ? "in " + name() : "last week";
	}

	/** "the week before" or "October". */
	String before() {
		return this.monthly ? previous().name() : "the week before";
	}

	/** What the outbox knows this summary by: "summary:2026-12-07", "monthly:2026-11". */
	String dedupKey() {
		return this.monthly ? "monthly:" + YearMonth.from(this.first) : "summary:" + this.first;
	}

}
