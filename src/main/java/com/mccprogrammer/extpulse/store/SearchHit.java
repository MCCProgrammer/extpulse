package com.mccprogrammer.extpulse.store;

/**
 * One listing in a store's search results.
 *
 * @param externalId the listing's ID on the store
 * @param publisher the publisher's name as the store shows it
 */
public record SearchHit(String externalId, String displayName, String publisher, long installs) {
}
