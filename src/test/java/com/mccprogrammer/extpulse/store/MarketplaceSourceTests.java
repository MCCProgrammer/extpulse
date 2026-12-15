package com.mccprogrammer.extpulse.store;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MarketplaceSourceTests {

	private static final String QUERY = "/_apis/public/gallery/extensionquery";

	@RegisterExtension
	static WireMockExtension marketplace = StoreTestSupport.wireMock();

	private MarketplaceSource source;

	@BeforeEach
	void createSource() {
		this.source = new MarketplaceSource(StoreTestSupport.propertiesFor(marketplace));
	}

	@Test
	void discoversEveryExtensionOfAPublisher() {
		stubQuery(18, "MCCProgrammer", "marketplace/publisher-MCCProgrammer.json");

		assertThat(this.source.discover("MCCProgrammer")).hasSize(5)
			.contains(new DiscoveredListing(Store.VS_MARKETPLACE, "MCCProgrammer.diff-checker",
					"mccprogrammer.diff-checker", "Diff Checker",
					marketplace.baseUrl() + "/items?itemName=MCCProgrammer.diff-checker"));
	}

	@Test
	void anUnknownPublisherHasNoListings() {
		stubQuery(18, "NoSuchPublisher", "marketplace/not-found.json");

		assertThat(this.source.discover("NoSuchPublisher")).isEmpty();
	}

	@Test
	void readsInstallsRatingAndVersion() {
		stubQuery(7, "MCCProgrammer.diff-checker", "marketplace/diff-checker.json");

		assertThat(this.source.fetchStats("MCCProgrammer.diff-checker"))
			.isEqualTo(new ListingStats(1764, new BigDecimal("1.00"), 1, "0.3.0"));
	}

	@Test
	void aProfileNamesTheListingAndItsPublisher() {
		stubQuery(7, "MCCProgrammer.diff-checker", "marketplace/diff-checker.json");

		assertThat(this.source.fetchProfile("MCCProgrammer.diff-checker")).isEqualTo(new ListingProfile("Diff Checker",
				"MCCProgrammer", marketplace.baseUrl() + "/items?itemName=MCCProgrammer.diff-checker",
				new ListingStats(1764, new BigDecimal("1.00"), 1, "0.3.0")));
	}

	@Test
	void featuresComeFromTheListingAndItsPackageJson() {
		stubQuery(7, "someone.markdown-helper", "marketplace/features-markdown-helper.json");
		marketplace.stubFor(get(
				"/_apis/public/gallery/publisher/someone/extension/markdown-helper/latest/assetbyname/Microsoft.VisualStudio.Code.Manifest")
			.willReturn(aResponse().withHeader("Content-Type", "application/json")
				.withBodyFile("marketplace/manifest-markdown-helper.json")));

		ListingFeatures features = this.source.fetchFeatures("someone.markdown-helper").orElseThrow();

		assertThat(features.version()).isEqualTo("3.6.3");
		assertThat(features.updatedOn()).isEqualTo(java.time.LocalDate.parse("2026-11-20"));
		assertThat(features.categories()).containsExactly("Formatters", "Programming Languages");
		assertThat(features.tags()).containsExactly("markdown", "toc");
		assertThat(features.commands()).containsExactly("Toc create", "Toc add sec numbers", "Print to HTML");
		assertThat(features.settings()).isEqualTo(3);
		assertThat(features.keybindings()).isEqualTo(2);
		assertThat(features.languages()).isEqualTo(1);
		assertThat(features.snippets()).isEqualTo(1);
		assertThat(features.themes()).isEqualTo(2);
		assertThat(features.views()).isEqualTo(3);
	}

	@Test
	void thePackageJsonRedirectIsFollowedOnceAndAnEmptyOneIsAnError() {
		stubQuery(7, "someone.markdown-helper", "marketplace/features-markdown-helper.json");
		marketplace.stubFor(get(urlPathMatching("/_apis/public/gallery/publisher/.*"))
			.willReturn(aResponse().withStatus(302).withHeader("Location", "/cdn/someone/package.json")));
		marketplace.stubFor(
				get("/cdn/someone/package.json").willReturn(aResponse().withHeader("Content-Type", "application/json")
					.withBodyFile("marketplace/manifest-markdown-helper.json")));

		assertThat(this.source.fetchFeatures("someone.markdown-helper").orElseThrow().commands()).hasSize(3);

		marketplace.stubFor(get("/cdn/someone/package.json").willReturn(aResponse().withStatus(200)));
		assertThatThrownBy(() -> this.source.fetchFeatures("someone.markdown-helper"))
			.isInstanceOf(StoreException.class)
			.hasMessageContaining("without it");
	}

	@Test
	void aMissingPackageJsonIsAStoreException() {
		stubQuery(7, "someone.markdown-helper", "marketplace/features-markdown-helper.json");
		marketplace.stubFor(
				get(urlPathMatching("/_apis/public/gallery/publisher/.*")).willReturn(aResponse().withStatus(500)));

		assertThatThrownBy(() -> this.source.fetchFeatures("someone.markdown-helper"))
			.isInstanceOf(StoreException.class);
	}

	@Test
	void anExtensionWithoutRatingsHasNoAverage() {
		stubQuery(7, "MCCProgrammer.debug-dataStructures-visualizer-extension",
				"marketplace/debug-dataStructures-visualizer-extension.json");

		assertThat(this.source.fetchStats("MCCProgrammer.debug-dataStructures-visualizer-extension"))
			.isEqualTo(new ListingStats(16217, null, 0, "2.0.0"));
	}

	@Test
	void anUnknownExtensionIsNotFound() {
		stubQuery(7, "MCCProgrammer.does-not-exist", "marketplace/not-found.json");

		assertThatThrownBy(() -> this.source.fetchStats("MCCProgrammer.does-not-exist"))
			.isInstanceOf(ListingNotFoundException.class);
	}

	@Test
	void sendsThePinnedApiVersionAndAsksOnlyForTheLatestVersion() {
		stubQuery(7, "MCCProgrammer.diff-checker", "marketplace/diff-checker.json");

		this.source.fetchStats("MCCProgrammer.diff-checker");

		marketplace.verify(postRequestedFor(urlEqualTo(QUERY))
			.withHeader("Accept", equalTo("application/json;api-version=7.2-preview.1"))
			.withHeader("User-Agent", containing("ExtPulse"))
			.withRequestBody(matchingJsonPath("$.flags", equalTo("769"))));
	}

	@Test
	void aServerErrorIsAStoreException() {
		marketplace.stubFor(post(QUERY).willReturn(aResponse().withStatus(500)));

		assertThatThrownBy(() -> this.source.fetchStats("MCCProgrammer.diff-checker"))
			.isInstanceOf(StoreException.class)
			.isNotInstanceOf(ListingNotFoundException.class);
	}

	@Test
	void aDroppedConnectionIsTriedOnceMore() {
		marketplace.stubFor(post(QUERY).inScenario("dropped")
			.whenScenarioStateIs(com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED)
			.willReturn(aResponse().withFault(com.github.tomakehurst.wiremock.http.Fault.CONNECTION_RESET_BY_PEER))
			.willSetStateTo("reset once"));
		marketplace.stubFor(post(QUERY).inScenario("dropped")
			.whenScenarioStateIs("reset once")
			.willReturn(aResponse().withHeader("Content-Type", "application/json")
				.withBodyFile("marketplace/diff-checker.json")));

		assertThat(this.source.fetchStats("MCCProgrammer.diff-checker").installs()).isEqualTo(1764);
		marketplace.verify(2, postRequestedFor(urlEqualTo(QUERY)));
	}

	@Test
	void aConnectionDroppedTwiceIsAStoreException() {
		marketplace.stubFor(post(QUERY)
			.willReturn(aResponse().withFault(com.github.tomakehurst.wiremock.http.Fault.CONNECTION_RESET_BY_PEER)));

		assertThatThrownBy(() -> this.source.fetchStats("MCCProgrammer.diff-checker"))
			.isInstanceOf(StoreException.class);
		marketplace.verify(2, postRequestedFor(urlEqualTo(QUERY)));
	}

	@Test
	void aSlowAnswerTimesOut() {
		marketplace.stubFor(
				post(QUERY).willReturn(aResponse().withFixedDelay((int) StoreTestSupport.READ_TIMEOUT.toMillis() * 4)
					.withBodyFile("marketplace/diff-checker.json")));

		assertThatThrownBy(() -> this.source.fetchStats("MCCProgrammer.diff-checker"))
			.isInstanceOf(StoreException.class);
	}

	@Test
	void readsReviewsWithThePublishersReply() {
		stubReviews("MCCProgrammer", "diff-checker", aResponse().withBodyFile("marketplace/reviews-diff-checker.json"));

		List<StoreReview> reviews = this.source.fetchReviews("MCCProgrammer.diff-checker");

		assertThat(reviews).singleElement().satisfies((review) -> {
			assertThat(review.externalId()).isEqualTo("326941");
			assertThat(review.rating()).isEqualTo(1);
			assertThat(review.text()).startsWith("Does not work for me.");
			assertThat(review.author()).isEqualTo("Reviewer 1");
			assertThat(review.productVersion()).isEqualTo("0.1.1");
			assertThat(review.postedAt()).isEqualTo(Instant.parse("2026-01-29T15:11:13.57Z"));
			assertThat(review.reply()).startsWith("Hi,");
		});
	}

	@Test
	void keepsRatingsWithoutTextAndDoesNotAskTheStoreToHideThem() {
		stubReviews("esbenp", "prettier-vscode", aResponse().withBodyFile("marketplace/reviews-prettier-vscode.json"));

		List<StoreReview> reviews = this.source.fetchReviews("esbenp.prettier-vscode");

		assertThat(reviews).hasSize(5);
		assertThat(reviews).filteredOn((review) -> review.text() == null)
			.singleElement()
			.satisfies((review) -> assertThat(review.rating()).isEqualTo(5));
		// filterOptions=1 would leave ratings without text out.
		marketplace.verify(getRequestedFor(
				urlPathEqualTo("/_apis/public/gallery/publishers/esbenp/extensions/prettier-vscode/reviews"))
			.withQueryParam("filterOptions", absent())
			.withHeader("Accept", equalTo("application/json;api-version=7.2-preview.1")));
	}

	@Test
	void leavesOutDeletedAndHiddenReviewsAndDeletedReplies() {
		stubReviews("MCCProgrammer", "diff-checker", aResponse().withBody("""
				{"reviews": [
				  {"id": 1, "userDisplayName": "A", "updatedDate": "2026-10-01T10:00:00Z", "rating": 4, "text": "ok",
				   "isDeleted": false, "isIgnored": false, "reply": {"replyText": "thanks", "isDeleted": true}},
				  {"id": 2, "userDisplayName": "B", "updatedDate": "2026-10-02T10:00:00Z", "rating": 1, "text": "x",
				   "isDeleted": true, "isIgnored": false},
				  {"id": 3, "userDisplayName": "C", "updatedDate": "2026-10-03T10:00:00Z", "rating": 1, "text": "spam",
				   "isDeleted": false, "isIgnored": true}
				]}"""));

		assertThat(this.source.fetchReviews("MCCProgrammer.diff-checker")).singleElement()
			.satisfies((review) -> assertThat(review.reply()).isNull());
	}

	@Test
	void reviewsOfAnUnknownExtensionAreNotFound() {
		stubReviews("MCCProgrammer", "gone", aResponse().withStatus(404));

		assertThatThrownBy(() -> this.source.fetchReviews("MCCProgrammer.gone"))
			.isInstanceOf(ListingNotFoundException.class);
		assertThatThrownBy(() -> this.source.fetchReviews("no-dot")).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void searchesAsVsCodesExtensionsViewDoes() {
		marketplace.stubFor(post(QUERY)
			.withRequestBody(matchingJsonPath("$.filters[0].criteria[1].value", equalTo("github markdown preview")))
			.willReturn(aResponse().withHeader("Content-Type", "application/json; charset=utf-8")
				.withBodyFile("marketplace/search-github-markdown-preview.json")));

		SearchResults results = this.source.search("github markdown preview").orElseThrow();

		assertThat(results.total()).isEqualTo(11040);
		assertThat(results.hits()).hasSize(15);
		assertThat(results.hits().getFirst()).isEqualTo(
				new SearchHit("bierner.github-markdown-preview", "GitHub Markdown Preview", "Matt Bierner", 821554));
		assertThat(results.positionOf("mccprogrammer.GITHUB-style-markdown-preview")).isEqualTo(12);
		assertThat(results.positionOf("someone.else")).isNull();
		marketplace.verify(postRequestedFor(urlEqualTo(QUERY))
			.withRequestBody(matchingJsonPath("$.filters[0].criteria[0].filterType", equalTo("8")))
			.withRequestBody(matchingJsonPath("$.filters[0].criteria[0].value", equalTo("Microsoft.VisualStudio.Code")))
			.withRequestBody(matchingJsonPath("$.filters[0].criteria[1].filterType", equalTo("10")))
			.withRequestBody(matchingJsonPath("$.filters[0].criteria[2].filterType", equalTo("12")))
			.withRequestBody(matchingJsonPath("$.filters[0].criteria[2].value", equalTo("4096")))
			.withRequestBody(matchingJsonPath("$.filters[0].pageSize", equalTo("100"))));
	}

	@Test
	void aSearchWithoutACountCountsWhatItShows() {
		marketplace
			.stubFor(post(QUERY).willReturn(aResponse().withHeader("Content-Type", "application/json").withBody("""
					{"results": [{"extensions": [{"publisher": {"publisherName": "someone"},
					  "extensionName": "thing", "displayName": "Thing"}]}]}""")));

		SearchResults results = this.source.search("thing").orElseThrow();

		assertThat(results.total()).isEqualTo(1);
		assertThat(results.hits()).containsExactly(new SearchHit("someone.thing", "Thing", "someone", 0));
	}

	@Test
	void aSearchThatFailsIsAStoreException() {
		marketplace.stubFor(post(QUERY).willReturn(aResponse().withStatus(500)));

		assertThatThrownBy(() -> this.source.search("thing")).isInstanceOf(StoreException.class)
			.hasMessageContaining("search thing failed");
	}

	private void stubReviews(String publisher, String name,
			com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder response) {
		marketplace.stubFor(get(
				urlPathEqualTo("/_apis/public/gallery/publishers/" + publisher + "/extensions/" + name + "/reviews"))
			.willReturn(response.withHeader("Content-Type", "application/json; charset=utf-8")));
	}

	private void stubQuery(int filterType, String value, String bodyFile) {
		marketplace.stubFor(post(QUERY)
			.withRequestBody(
					matchingJsonPath("$.filters[0].criteria[0].filterType", equalTo(String.valueOf(filterType))))
			.withRequestBody(matchingJsonPath("$.filters[0].criteria[0].value", equalTo(value)))
			.willReturn(
					aResponse().withHeader("Content-Type", "application/json; charset=utf-8").withBodyFile(bodyFile)));
	}

}
