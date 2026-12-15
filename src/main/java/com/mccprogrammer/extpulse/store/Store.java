package com.mccprogrammer.extpulse.store;

import java.util.Arrays;
import java.util.Optional;

/**
 * The stores ExtPulse reads. The names match the values allowed in
 * {@code listings.store}.
 */
public enum Store {

	VS_MARKETPLACE("VS Code Marketplace", "marketplace"),

	OPEN_VSX("Open VSX", "open-vsx"),

	CHROME_WEB_STORE("Chrome Web Store", "chrome-web-store");

	private final String displayName;

	private final String slug;

	Store(String displayName, String slug) {
		this.displayName = displayName;
		this.slug = slug;
	}

	/** The store as it is written in addresses, such as a badge's. */
	public String slug() {
		return this.slug;
	}

	/** The store written as {@link #slug()}, if there is one. */
	public static Optional<Store> ofSlug(String slug) {
		return Arrays.stream(values()).filter((store) -> store.slug.equals(slug)).findFirst();
	}

	/** The store's name as people write it, for messages. */
	public String displayName() {
		return this.displayName;
	}

	/**
	 * Whether the publisher can reply to reviews on this store (Open VSX has no replies).
	 */
	public boolean hasReplies() {
		return this != OPEN_VSX;
	}

}
