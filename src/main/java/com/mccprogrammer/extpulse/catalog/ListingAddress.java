package com.mccprogrammer.extpulse.catalog;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.mccprogrammer.extpulse.store.Store;

/**
 * A listing's ID on its store, from what people paste: the ID itself or the address of
 * the listing's page.
 */
final class ListingAddress {

	private static final Pattern MARKETPLACE_PAGE = Pattern.compile("[?&]itemName=([^&#\\s]+)");

	private static final Pattern OPEN_VSX_PAGE = Pattern.compile("/extension/([^/?#\\s]+)/([^/?#\\s]+)");

	private static final Pattern CHROME_ITEM_ID = Pattern.compile("(?:^|/)([a-p]{32})(?:[/?#]|$)");

	private ListingAddress() {
	}

	/**
	 * {@code publisher.name} on the Marketplace, {@code namespace/name} on Open VSX (a
	 * {@code namespace.name} is accepted too) and the 32-letter item ID on the Chrome Web
	 * Store.
	 */
	static String externalId(Store store, String input) {
		String value = input.strip();
		return switch (store) {
			case VS_MARKETPLACE -> {
				Matcher page = MARKETPLACE_PAGE.matcher(value);
				yield page.find() ? page.group(1) : value;
			}
			case OPEN_VSX -> {
				Matcher page = OPEN_VSX_PAGE.matcher(value);
				if (page.find()) {
					yield page.group(1) + "/" + page.group(2);
				}
				// The VS Code ID (redhat.java) names the same extension.
				int dot = value.indexOf('.');
				yield (value.indexOf('/') < 0 && dot > 0) ? value.substring(0, dot) + "/" + value.substring(dot + 1)
						: value;
			}
			case CHROME_WEB_STORE -> {
				Matcher item = CHROME_ITEM_ID.matcher(value.toLowerCase(Locale.ROOT));
				yield item.find() ? item.group(1) : value;
			}
		};
	}

}
