package com.mccprogrammer.extpulse.catalog;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.mccprogrammer.extpulse.TestAccounts;
import com.mccprogrammer.extpulse.TestcontainersConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Following search terms through the API and the page, with the real store adapters
 * pointed at WireMock.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = "extpulse.collection.cron=-")
@AutoConfigureMockMvc
class SearchTermsTests {

	@RegisterExtension
	static WireMockExtension stores = WireMockExtension.newInstance()
		.options(wireMockConfig().dynamicPort().usingFilesUnderClasspath("wiremock").http2PlainDisabled(true))
		.build();

	@DynamicPropertySource
	static void storesOnWireMock(DynamicPropertyRegistry registry) {
		registry.add("extpulse.stores.marketplace-url", stores::baseUrl);
		registry.add("extpulse.stores.open-vsx-url", stores::baseUrl);
		registry.add("extpulse.stores.chrome-web-store-url", stores::baseUrl);
	}

	@Autowired
	private MockMvc mvc;

	@Autowired
	private JdbcClient jdbc;

	private String token;

	private long extension;

	@BeforeEach
	void anExtensionOnOpenVsx() throws Exception {
		this.jdbc.sql("DELETE FROM users").update();
		this.token = TestAccounts.tokenFor(this.mvc, "miguel@example.com");
		long publisher = id("INSERT INTO publishers (user_id, name) VALUES (%d, 'MCCProgrammer') RETURNING id"
			.formatted(TestAccounts.idOf(this.jdbc, "miguel@example.com")));
		this.extension = id("""
				INSERT INTO extensions (publisher_id, display_name) VALUES (%d, 'GitHub Style Markdown Preview')
				RETURNING id""".formatted(publisher));
		id("""
				INSERT INTO listings (extension_id, store, external_id)
				VALUES (%d, 'OPEN_VSX', 'MCCProgrammer/github-style-markdown-preview') RETURNING id"""
			.formatted(this.extension));
		stores.stubFor(WireMock.get(urlPathEqualTo("/api/-/search"))
			.withQueryParam("query", equalTo("github markdown preview"))
			.willReturn(aResponse().withHeader("Content-Type", "application/json")
				.withBodyFile("open-vsx/search-github-markdown-preview.json")));
		stores.stubFor(WireMock.get(urlPathEqualTo("/api/-/search"))
			.withQueryParam("query", equalTo("down"))
			.willReturn(aResponse().withStatus(503)));
	}

	@Test
	void aTermIsSearchedAtOnce() throws Exception {
		add("OPEN_VSX", "  github   markdown preview ").andExpect(status().isCreated())
			.andExpect(jsonPath("$.term").value("github markdown preview"))
			.andExpect(jsonPath("$.externalId").value("MCCProgrammer/github-style-markdown-preview"));

		assertThat(this.jdbc.sql("SELECT position, results, jsonb_array_length(top) AS top FROM search_ranks")
			.query()
			.singleRow()).containsEntry("position", 1).containsEntry("results", 3002L).containsEntry("top", 8);
		assertThat(this.jdbc.sql("SELECT top -> 1 ->> 'externalId' FROM search_ranks").query(String.class).single())
			.isEqualTo("shd101wyy/markdown-preview-enhanced");
		// Once per store, whatever the case.
		add("OPEN_VSX", "GitHub Markdown Preview").andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("\"GitHub Markdown Preview\" is already followed on Open VSX"));
	}

	@Test
	void aStoreThatIsDownLeavesTheTermForTheCollection() throws Exception {
		add("OPEN_VSX", "down").andExpect(status().isCreated());

		assertThat(this.jdbc.sql("SELECT count(*) FROM search_terms").query(Long.class).single()).isOne();
		assertThat(this.jdbc.sql("SELECT count(*) FROM search_ranks").query(Long.class).single()).isZero();
	}

	@Test
	void onlyAStoreTheExtensionIsOnAndSearchable() throws Exception {
		add("VS_MARKETPLACE", "markdown").andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.detail").value("This extension isn't on VS Code Marketplace"));
		add("CHROME_WEB_STORE", "markdown").andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.detail").value("Chrome Web Store's search can't be followed"));
		add("OPEN_VSX", "   ").andExpect(status().isBadRequest());
		add("OPEN_VSX", "x".repeat(101)).andExpect(status().isBadRequest());

		for (int i = 0; i < SearchTerms.MAX_PER_EXTENSION; i++) {
			id("INSERT INTO search_terms (extension_id, store, term) VALUES (%d, 'OPEN_VSX', 'term %d') RETURNING id"
				.formatted(this.extension, i));
		}
		add("OPEN_VSX", "one more").andExpect(status().isConflict());
	}

	@Test
	void onlyTheOwnerAddsOrRemoves() throws Exception {
		String other = TestAccounts.tokenFor(this.mvc, "someone@example.com");
		long term = id(
				"INSERT INTO search_terms (extension_id, store, term) VALUES (%d, 'OPEN_VSX', 'mine') RETURNING id"
					.formatted(this.extension));

		this.mvc
			.perform(
					post("/api/extensions/{id}/search-terms", this.extension).header("Authorization", "Bearer " + other)
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"store\":\"OPEN_VSX\",\"term\":\"markdown\"}"))
			.andExpect(status().isNotFound());
		this.mvc.perform(delete("/api/search-terms/{id}", term).header("Authorization", "Bearer " + other))
			.andExpect(status().isNotFound());
		this.mvc.perform(delete("/api/search-terms/{id}", term).header("Authorization", "Bearer " + this.token))
			.andExpect(status().isNoContent());
		assertThat(this.jdbc.sql("SELECT count(*) FROM search_terms").query(Long.class).single()).isZero();
	}

	@Test
	void thePageFormsAddAndRemove() throws Exception {
		MockHttpSession session = TestAccounts.signIn(this.mvc, "miguel@example.com");

		this.mvc
			.perform(post("/app/extensions/{id}/search-terms", this.extension).session(session)
				.with(csrf())
				.param("store", "OPEN_VSX")
				.param("term", "github markdown preview"))
			.andExpect(redirectedUrl("/app/extensions/" + this.extension + "#search"))
			.andExpect(flash().attribute("notice", "Following \"github markdown preview\" on Open VSX."));
		this.mvc
			.perform(post("/app/extensions/{id}/search-terms", this.extension).session(session)
				.with(csrf())
				.param("store", "OPEN_VSX")
				.param("term", "github markdown preview"))
			.andExpect(flash().attribute("error", "\"github markdown preview\" is already followed on Open VSX"));
		this.mvc
			.perform(post("/app/extensions/{id}/search-terms", this.extension).session(session)
				.with(csrf())
				.param("store", "OPEN_VSX"))
			.andExpect(flash().attribute("error", "Choose a store and type a search term of up to 100 characters."));
		long term = this.jdbc.sql("SELECT id FROM search_terms").query(Long.class).single();

		this.mvc
			.perform(post("/app/extensions/{id}/search-terms/{t}/remove", this.extension, term).session(session)
				.with(csrf()))
			.andExpect(redirectedUrl("/app/extensions/" + this.extension + "#search"))
			.andExpect(flash().attribute("notice", "Search term removed."));
		this.mvc
			.perform(post("/app/extensions/{id}/search-terms/{t}/remove", this.extension, term).session(session)
				.with(csrf()))
			.andExpect(flash().attribute("error", "You have no search term " + term));
	}

	@Test
	void anInstantSearchMarksYourExtensionsAndWhetherTheyFollowTheTerm() throws Exception {
		search("OPEN_VSX", "github  markdown preview").andExpect(status().isOk())
			.andExpect(jsonPath("$.term").value("github markdown preview"))
			.andExpect(jsonPath("$.total").value(3002))
			.andExpect(jsonPath("$.results.length()").value(8))
			.andExpect(jsonPath("$.results[0].you").value(true))
			.andExpect(jsonPath("$.results[0].extensionId").value(this.extension))
			.andExpect(jsonPath("$.results[1].you").value(false))
			.andExpect(jsonPath("$.yours[0].position").value(1))
			.andExpect(jsonPath("$.yours[0].followed").value(false));
		assertThat(this.jdbc.sql("SELECT count(*) FROM search_ranks").query(Long.class).single()).isZero();

		add("OPEN_VSX", "GitHub Markdown Preview").andExpect(status().isCreated());
		search("OPEN_VSX", "github markdown preview").andExpect(jsonPath("$.yours[0].followed").value(true));
		// Not on the Marketplace: no extension of yours to mark there.
		stores.stubFor(WireMock.post("/_apis/public/gallery/extensionquery")
			.willReturn(aResponse().withHeader("Content-Type", "application/json")
				.withBodyFile("marketplace/search-github-markdown-preview.json")));
		search("VS_MARKETPLACE", "github markdown preview").andExpect(jsonPath("$.total").value(11040))
			.andExpect(jsonPath("$.yours.length()").value(0));
	}

	@Test
	void anInstantSearchNeedsWordsAStoreWithASearchAndTheStore() throws Exception {
		search("OPEN_VSX", "   ").andExpect(status().isBadRequest());
		search("OPEN_VSX", "x".repeat(101)).andExpect(status().isBadRequest());
		search("CHROME_WEB_STORE", "markdown").andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.detail").value("Chrome Web Store's search can't be read"));
		search("OPEN_VSX", "down").andExpect(status().isBadGateway());
	}

	@Test
	void theSearchPageShowsResultsAndOffersToFollow() throws Exception {
		MockHttpSession session = TestAccounts.signIn(this.mvc, "miguel@example.com");

		this.mvc.perform(
				get("/app/search").session(session).param("store", "OPEN_VSX").param("q", "github markdown preview"))
			.andExpect(status().isOk())
			.andExpect(content().string(allOf(containsString("3,002 results for “github markdown preview” on Open VSX"),
					containsString(">You</span>"), containsString("2,701,942"), containsString("Follow every day"),
					containsString("name=\"term\" value=\"github markdown preview\""))));
		this.mvc.perform(get("/app/search").session(session).param("store", "OPEN_VSX").param("q", "down"))
			.andExpect(content().string(containsString("Open VSX could not be read; try again later.")));
		this.mvc.perform(get("/app/search").session(session))
			.andExpect(content().string(allOf(containsString("Words"), not(containsString("Results</h2>")))));
	}

	private ResultActions search(String store, String q) throws Exception {
		return this.mvc.perform(
				get("/api/search").header("Authorization", "Bearer " + this.token).param("store", store).param("q", q));
	}

	private ResultActions add(String store, String term) throws Exception {
		return this.mvc.perform(post("/api/extensions/{id}/search-terms", this.extension)
			.header("Authorization", "Bearer " + this.token)
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"store\":\"%s\",\"term\":\"%s\"}".formatted(store, term)));
	}

	private long id(String sql) {
		return this.jdbc.sql(sql).query(Long.class).single();
	}

}
