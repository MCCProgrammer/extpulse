package com.mccprogrammer.extpulse.store;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OpenVsxSourceTests {

	@RegisterExtension
	static WireMockExtension openVsx = StoreTestSupport.wireMock();

	private OpenVsxSource source;

	@BeforeEach
	void createSource() {
		this.source = new OpenVsxSource(StoreTestSupport.propertiesFor(openVsx));
	}

	@Test
	void discoversEveryExtensionOfANamespace() {
		stub("/api/MCCProgrammer", 200, "open-vsx/namespace-MCCProgrammer.json");
		for (String name : new String[] { "debug-dataStructures-visualizer-extension",
				"debug-sorting-algorithms-visualizer", "diff-checker", "github-style-markdown-preview", "markify" }) {
			stub("/api/MCCProgrammer/" + name, 200, "open-vsx/MCCProgrammer-" + name + ".json");
		}

		assertThat(this.source.discover("MCCProgrammer")).hasSize(5)
			.contains(new DiscoveredListing(Store.OPEN_VSX, "MCCProgrammer/diff-checker", "mccprogrammer.diff-checker",
					"Diff Checker", openVsx.baseUrl() + "/extension/MCCProgrammer/diff-checker"));
	}

	@Test
	void anUnknownNamespaceHasNoListings() {
		stub("/api/NoSuchPublisherXyz123", 404, "open-vsx/namespace-not-found.json");

		assertThat(this.source.discover("NoSuchPublisherXyz123")).isEmpty();
	}

	@Test
	void readsDownloadsAndVersionOfAnExtensionWithoutReviews() {
		stub("/api/MCCProgrammer/diff-checker", 200, "open-vsx/MCCProgrammer-diff-checker.json");

		assertThat(this.source.fetchStats("MCCProgrammer/diff-checker"))
			.isEqualTo(new ListingStats(1450, null, 0, "0.3.0"));
	}

	@Test
	void readsTheAverageRatingWhenThereAreReviews() {
		stub("/api/redhat/java", 200, "open-vsx/redhat-java.json");

		assertThat(this.source.fetchStats("redhat/java"))
			.isEqualTo(new ListingStats(46993751, new BigDecimal("5.00"), 16, "1.59.2026102408"));
	}

	@Test
	void aProfileNamesTheExtensionAndItsNamespace() {
		stub("/api/redhat/java", 200, "open-vsx/redhat-java.json");

		assertThat(this.source.fetchProfile("redhat/java")).isEqualTo(new ListingProfile(
				"Language Support for Java(TM) by Red Hat", "Red Hat", openVsx.baseUrl() + "/extension/redhat/java",
				new ListingStats(46993751, new BigDecimal("5.00"), 16, "1.59.2026102408")));
	}

	@Test
	void featuresFollowOneRedirectToThePackageJson() {
		stubExtensionWithManifest("/api/someone/markdown-helper/3.6.3/file/package.json");
		openVsx.stubFor(get("/api/someone/markdown-helper/3.6.3/file/package.json").willReturn(
				aResponse().withStatus(302).withHeader("Location", "/files/someone/markdown-helper/package.json")));
		openVsx.stubFor(get("/files/someone/markdown-helper/package.json")
			.willReturn(aResponse().withHeader("Content-Type", "application/json")
				.withBodyFile("marketplace/manifest-markdown-helper.json")));

		ListingFeatures features = this.source.fetchFeatures("someone/markdown-helper").orElseThrow();

		assertThat(features.version()).isEqualTo("3.6.3");
		assertThat(features.updatedOn()).isEqualTo(java.time.LocalDate.parse("2026-11-21"));
		assertThat(features.tags()).containsExactly("markdown", "table of contents");
		assertThat(features.categories()).containsExactly("Formatters");
		assertThat(features.commands()).hasSize(3);
	}

	@Test
	void aPackageJsonElsewhereOrMissingIsAStoreException() {
		stubExtensionWithManifest("/api/someone/markdown-helper/3.6.3/file/package.json");
		openVsx.stubFor(get("/api/someone/markdown-helper/3.6.3/file/package.json")
			.willReturn(aResponse().withStatus(302).withHeader("Location", "http://attacker.example/package.json")));

		assertThatThrownBy(() -> this.source.fetchFeatures("someone/markdown-helper"))
			.isInstanceOf(StoreException.class)
			.hasMessageContaining("unexpected host");

		openVsx
			.stubFor(get("/api/someone/markdown-helper/3.6.3/file/package.json").willReturn(aResponse().withStatus(302)
				.withHeader("Location", "/api/someone/markdown-helper/3.6.3/file/package.json")));
		assertThatThrownBy(() -> this.source.fetchFeatures("someone/markdown-helper"))
			.hasMessageContaining("redirected more than once");
	}

	@Test
	void anExtensionWithoutAPackageJsonLinkHasNoFeatures() {
		openVsx.stubFor(get("/api/someone/bare").willReturn(aResponse().withHeader("Content-Type", "application/json")
			.withBody("{\"namespace\": \"someone\", \"name\": \"bare\", \"version\": \"1.0.0\"}")));

		assertThatThrownBy(() -> this.source.fetchFeatures("someone/bare")).isInstanceOf(StoreException.class)
			.hasMessageContaining("has no package.json");
	}

	@Test
	void anUnknownExtensionIsNotFound() {
		stub("/api/MCCProgrammer/does-not-exist", 404, "open-vsx/not-found.json");

		assertThatThrownBy(() -> this.source.fetchStats("MCCProgrammer/does-not-exist"))
			.isInstanceOf(ListingNotFoundException.class);
	}

	@Test
	void rejectsAnIdThatIsNotNamespaceSlashName() {
		assertThatThrownBy(() -> this.source.fetchStats("MCCProgrammer.diff-checker"))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void aServerErrorIsAStoreException() {
		openVsx.stubFor(get("/api/MCCProgrammer/diff-checker").willReturn(aResponse().withStatus(503)));

		assertThatThrownBy(() -> this.source.fetchStats("MCCProgrammer/diff-checker"))
			.isInstanceOf(StoreException.class)
			.isNotInstanceOf(ListingNotFoundException.class);
	}

	@Test
	void readsReviewsKeyedByTheirAuthor() {
		stub("/api/redhat/java/reviews", 200, "open-vsx/reviews-redhat-java.json");

		List<StoreReview> reviews = this.source.fetchReviews("redhat/java");

		assertThat(reviews).hasSize(16);
		assertThat(reviews.getFirst()).isEqualTo(new StoreReview("github:reviewer1", 5, null, "reviewer1", null,
				Instant.parse("2020-04-24T12:49:42.939089Z"), null));
		assertThat(reviews).filteredOn((review) -> review.text() != null).hasSize(3);
	}

	@Test
	void anExtensionWithoutReviewsHasNone() {
		stub("/api/MCCProgrammer/diff-checker/reviews", 200, "open-vsx/reviews-MCCProgrammer-diff-checker.json");

		assertThat(this.source.fetchReviews("MCCProgrammer/diff-checker")).isEmpty();
	}

	@Test
	void reviewsOfAnUnknownExtensionAreNotFound() {
		stub("/api/MCCProgrammer/does-not-exist/reviews", 404, "open-vsx/not-found.json");

		assertThatThrownBy(() -> this.source.fetchReviews("MCCProgrammer/does-not-exist"))
			.isInstanceOf(ListingNotFoundException.class);
	}

	@Test
	void searchesByRelevanceLikeTheWebsite() {
		openVsx.stubFor(get(urlPathEqualTo("/api/-/search")).withQueryParam("query", equalTo("github markdown preview"))
			.withQueryParam("size", equalTo("100"))
			.withQueryParam("sortBy", equalTo("relevance"))
			.willReturn(aResponse().withHeader("Content-Type", "application/json")
				.withBodyFile("open-vsx/search-github-markdown-preview.json")));

		SearchResults results = this.source.search("github markdown preview").orElseThrow();

		assertThat(results.total()).isEqualTo(3002);
		assertThat(results.hits()).hasSize(8);
		assertThat(results.hits().get(1)).isEqualTo(new SearchHit("shd101wyy/markdown-preview-enhanced",
				"Markdown Preview Enhanced", "shd101wyy", 2701942));
		assertThat(results.positionOf("MCCProgrammer/github-style-markdown-preview")).isEqualTo(1);
	}

	@Test
	void aSearchWithNothingFoundOrNoAnswer() {
		openVsx.stubFor(get(urlPathEqualTo("/api/-/search")).withQueryParam("query", equalTo("nothing"))
			.willReturn(aResponse().withHeader("Content-Type", "application/json").withBody("{\"extensions\": []}")));
		openVsx.stubFor(get(urlPathEqualTo("/api/-/search")).withQueryParam("query", equalTo("down"))
			.willReturn(aResponse().withStatus(503)));
		openVsx.stubFor(get(urlPathEqualTo("/api/-/search")).withQueryParam("query", equalTo("empty"))
			.willReturn(aResponse().withStatus(200)));

		assertThat(this.source.search("nothing").orElseThrow()).isEqualTo(new SearchResults(0, List.of()));
		assertThatThrownBy(() -> this.source.search("down")).isInstanceOf(StoreException.class);
		assertThatThrownBy(() -> this.source.search("empty")).isInstanceOf(StoreException.class)
			.hasMessageContaining("empty body");
	}

	@Test
	void nameAndCountFallBackWhenMissing() {
		openVsx.stubFor(get(urlPathEqualTo("/api/-/search"))
			.willReturn(aResponse().withHeader("Content-Type", "application/json")
				.withBody("{\"extensions\": [{\"namespace\": \"someone\", \"name\": \"thing\"}]}")));

		assertThat(this.source.search("thing").orElseThrow())
			.isEqualTo(new SearchResults(1, List.of(new SearchHit("someone/thing", "thing", "someone", 0))));
	}

	private void stubExtensionWithManifest(String manifestPath) {
		openVsx.stubFor(get("/api/someone/markdown-helper")
			.willReturn(aResponse().withHeader("Content-Type", "application/json").withBody("""
					{"namespace": "someone", "name": "markdown-helper", "displayName": "Markdown Helper",
					 "version": "3.6.3", "timestamp": "2026-11-21T08:00:00Z", "downloadCount": 900,
					 "categories": ["Formatters"], "tags": ["markdown", "table of contents"],
					 "files": {"manifest": "%s%s"}}""".formatted(openVsx.baseUrl(), manifestPath))));
	}

	private void stub(String path, int status, String bodyFile) {
		openVsx.stubFor(get(path).willReturn(
				aResponse().withStatus(status).withHeader("Content-Type", "application/json").withBodyFile(bodyFile)));
	}

}
