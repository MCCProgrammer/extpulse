package com.mccprogrammer.extpulse.store;

/**
 * A listing as its store shows it, found by its ID: what naming a listing that wasn't
 * found through its publisher needs, such as a competitor's.
 *
 * @param publisher the publisher's name, or {@code null} where the store doesn't show it
 * (the Chrome Web Store)
 * @param url the listing's page on the store
 */
public record ListingProfile(String displayName, String publisher, String url, ListingStats stats) {
}
