package com.mccprogrammer.extpulse.store;

import java.net.URI;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ManifestsTests {

	private static final URI MARKETPLACE = URI.create("https://marketplace.visualstudio.com");

	private static final List<String> FILES = List.of("gallery.vsassets.io");

	@Test
	void theStoresOwnHostOrItsFileDomainsOverHttps() {
		assertThat(allowed("https://marketplace.visualstudio.com/_apis/x")).isTrue();
		assertThat(allowed("https://yzhang.gallery.vsassets.io/_apis/x")).isTrue();
		assertThat(allowed("https://gallery.vsassets.io/x")).isTrue();
		assertThat(allowed("http://yzhang.gallery.vsassets.io/x")).isFalse();
		assertThat(allowed("https://evilgallery.vsassets.io/x")).isFalse();
		assertThat(allowed("https://gallery.vsassets.io.evil.example/x")).isFalse();
		assertThat(allowed("https://marketplace.visualstudio.com:8443/x")).isFalse();
		assertThat(allowed("file:///etc/passwd")).isFalse();
	}

	private static boolean allowed(String url) {
		return Manifests.allowed(URI.create(url), MARKETPLACE, FILES);
	}

}
