package com.mccprogrammer.extpulse.catalog;

import com.mccprogrammer.extpulse.store.Store;

/**
 * Words a user wants one of their extensions found by on a store's search.
 *
 * @param externalId the extension's own listing on that store, which the search looks
 * for; {@code null} if the listing was removed since
 */
public record SearchTerm(long id, long extensionId, Store store, String term, String externalId) {
}
