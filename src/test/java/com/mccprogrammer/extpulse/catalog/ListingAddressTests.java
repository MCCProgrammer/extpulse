package com.mccprogrammer.extpulse.catalog;

import com.mccprogrammer.extpulse.store.Store;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ListingAddressTests {

	@Test
	void aMarketplaceIdOrPage() {
		assertThat(ListingAddress.externalId(Store.VS_MARKETPLACE, " yzhang.markdown-all-in-one "))
			.isEqualTo("yzhang.markdown-all-in-one");
		assertThat(ListingAddress.externalId(Store.VS_MARKETPLACE,
				"https://marketplace.visualstudio.com/items?itemName=yzhang.markdown-all-in-one&ssr=false#review"))
			.isEqualTo("yzhang.markdown-all-in-one");
	}

	@Test
	void anOpenVsxIdPageOrVsCodeId() {
		assertThat(ListingAddress.externalId(Store.OPEN_VSX, "redhat/java")).isEqualTo("redhat/java");
		assertThat(ListingAddress.externalId(Store.OPEN_VSX, "redhat.java")).isEqualTo("redhat/java");
		assertThat(ListingAddress.externalId(Store.OPEN_VSX, "https://open-vsx.org/extension/redhat/java/reviews"))
			.isEqualTo("redhat/java");
		assertThat(ListingAddress.externalId(Store.OPEN_VSX, "nonsense")).isEqualTo("nonsense");
	}

	@Test
	void aChromeItemIdOrPage() {
		String id = "kpjlaobgikkhpngdkladodopdkigmdei";
		assertThat(ListingAddress.externalId(Store.CHROME_WEB_STORE, id)).isEqualTo(id);
		assertThat(ListingAddress.externalId(Store.CHROME_WEB_STORE,
				"https://chromewebstore.google.com/detail/directors-cut-for-letterb/" + id + "?hl=en"))
			.isEqualTo(id);
		assertThat(ListingAddress.externalId(Store.CHROME_WEB_STORE, "not an id")).isEqualTo("not an id");
	}

}
