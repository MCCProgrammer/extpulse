package com.mccprogrammer.extpulse.alerts;

/**
 * What a rule watches. The names match the values allowed in {@code alert_rules.type}.
 */
public enum AlertType {

	/** A new review with at most {@code threshold} stars (default 2). */
	LOW_RATING,

	/**
	 * A day's gain on a listing of at least {@code threshold} (default 10) and more than
	 * twice its usual.
	 */
	INSTALL_SPIKE,

	/** A listing shows a new version. */
	NEW_VERSION,

	/** A listing has had no new numbers for 2 days. */
	COLLECTION_FAILING,

	/** Mondays: the week's gains and new reviews. */
	WEEKLY_SUMMARY,

	/** The 1st of each month: the month's gains, its best day and new reviews. */
	MONTHLY_SUMMARY,

	/**
	 * An extension passes a round number of installs across its stores: every 100 up to
	 * 1,000, every 1,000 up to 100,000, then every 10,000.
	 */
	MILESTONE

}
