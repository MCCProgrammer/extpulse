package com.mccprogrammer.extpulse.catalog;

import com.mccprogrammer.extpulse.store.Store;

/**
 * Another publisher's listing that a user compares one of their extensions with, on the
 * same store.
 *
 * @param extensionId the user's extension it competes with
 * @param publisher the publisher's name, or {@code null} where the store doesn't show it
 */
public record Competitor(long id, long extensionId, Store store, String externalId, String displayName,
		String publisher, String url) {
}
