package com.mccprogrammer.extpulse.stats;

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
import org.springframework.cache.CacheManager;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Comparing what extensions declare, with Open VSX on WireMock. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = "extpulse.collection.cron=-")
@AutoConfigureMockMvc
class FeatureComparisonTests {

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

	@Autowired
	private CacheManager caches;

	private String token;

	private long extension;

	@BeforeEach
	void markifyAndTwoCompetitorsOnOpenVsx() throws Exception {
		this.jdbc.sql("DELETE FROM users").update();
		this.caches.getCache("listing-features").clear();
		this.token = TestAccounts.tokenFor(this.mvc, "miguel@example.com");
		long publisher = id("INSERT INTO publishers (user_id, name) VALUES (%d, 'MCCProgrammer') RETURNING id"
			.formatted(TestAccounts.idOf(this.jdbc, "miguel@example.com")));
		this.extension = id("INSERT INTO extensions (publisher_id, display_name) VALUES (%d, 'Markify') RETURNING id"
			.formatted(publisher));
		id("""
				INSERT INTO listings (extension_id, store, external_id, url)
				VALUES (%d, 'OPEN_VSX', 'MCCProgrammer/markify', 'https://open-vsx.org/extension/MCCProgrammer/markify')
				RETURNING id""".formatted(this.extension));
		competitor("OPEN_VSX", "someone/markdown-helper", "Markdown Helper");
		competitor("OPEN_VSX", "other/md-tools", "MD Tools");
		competitor("VS_MARKETPLACE", "other.md-tools", "MD Tools");
		extension("MCCProgrammer/markify", "[\"markdown\"]", "[\"Other\"]",
				"{\"contributes\": {\"commands\": [{\"command\": \"markify.convert\", \"title\": \"Convert\"}]}}");
		extension("someone/markdown-helper", "[\"markdown\", \"toc\", \"preview\"]", "[\"Formatters\"]", null);
		extension("other/md-tools", "[\"TOC\", \"tables\"]", "[\"Formatters\", \"Other\"]",
				"{\"contributes\": {\"commands\": []}}");
	}

	@Test
	void theTagsTheyUseAndIDontComeFirstWithWhoUsesThem() throws Exception {
		api("OPEN_VSX").andExpect(status().isOk())
			.andExpect(jsonPath("$.columns[*].name").value(contains("Markify", "Markdown Helper", "MD Tools")))
			.andExpect(jsonPath("$.columns[0].you").value(true))
			.andExpect(jsonPath("$.columns[0].features.commands").value(contains("Convert")))
			.andExpect(jsonPath("$.columns[1].features.commands.length()").value(3))
			.andExpect(jsonPath("$.columns[1].features.settings").value(3))
			// TOC and toc are one tag, used by both.
			.andExpect(jsonPath("$.missingTags[*].value").value(contains("toc", "preview", "tables")))
			.andExpect(jsonPath("$.missingTags[0].usedBy").value(contains("Markdown Helper", "MD Tools")))
			.andExpect(jsonPath("$.missingCategories[*].value").value(contains("Formatters")));

		// The second look comes from the cache.
		api("OPEN_VSX").andExpect(status().isOk());
		stores.verify(1, getRequestedFor(urlEqualTo("/api/someone/markdown-helper")));
	}

	@Test
	void aCompetitorThatCantBeReadIsSaidSoAndTheRestStillShows() throws Exception {
		stores.stubFor(WireMock.get("/api/other/md-tools").willReturn(aResponse().withStatus(503)));

		api("OPEN_VSX").andExpect(status().isOk())
			.andExpect(jsonPath("$.columns[2].problem").value("Couldn't be read from the store; try again later."))
			.andExpect(jsonPath("$.missingTags[*].value").value(contains("preview", "toc")));
	}

	@Test
	void thePageShowsTheTableAndTheCommands() throws Exception {
		this.mvc
			.perform(get("/app/extensions/{id}/compare", this.extension).param("store", "OPEN_VSX")
				.session(TestAccounts.signIn(this.mvc, "miguel@example.com")))
			.andExpect(status().isOk())
			.andExpect(content().string(allOf(containsString("What each declares on Open VSX"),
					containsString("toc · 2"), containsString("Formatters (2)"), containsString("Toc add sec numbers"),
					containsString("Print to HTML"), containsString("3 commands"))));
	}

	@Test
	void onlyTheVsCodeStoresAndOnlyWithCompetitors() throws Exception {
		api("CHROME_WEB_STORE").andExpect(status().isBadRequest());
		this.jdbc.sql("DELETE FROM competitors WHERE store = 'OPEN_VSX'").update();
		api("OPEN_VSX").andExpect(status().isNotFound())
			.andExpect(jsonPath("$.detail").value("Markify has no competitor on Open VSX"));
	}

	private ResultActions api(String store) throws Exception {
		return this.mvc.perform(get("/api/extensions/{id}/competitors/features", this.extension).param("store", store)
			.header("Authorization", "Bearer " + this.token));
	}

	private void competitor(String store, String externalId, String name) {
		id("""
				INSERT INTO competitors (extension_id, store, external_id, display_name, url)
				VALUES (%d, '%s', '%s', '%s', 'https://example.com') RETURNING id""".formatted(this.extension, store,
				externalId, name));
	}

	/** An Open VSX extension; without a manifest, the shared test one. */
	private void extension(String id, String tags, String categories, String manifest) {
		String manifestPath = "/files/" + id + "/package.json";
		stores.stubFor(WireMock.get("/api/" + id)
			.willReturn(aResponse().withHeader("Content-Type", "application/json")
				.withBody("""
						{"namespace": "%s", "name": "%s", "version": "1.0.0", "tags": %s, "categories": %s,
						 "files": {"manifest": "%s%s"}}""".formatted(id.split("/")[0], id.split("/")[1], tags,
						categories, stores.baseUrl(), manifestPath))));
		stores
			.stubFor(WireMock.get(manifestPath)
				.willReturn((manifest != null)
						? aResponse().withHeader("Content-Type", "application/json").withBody(manifest)
						: aResponse().withHeader("Content-Type", "application/json")
							.withBodyFile("marketplace/manifest-markdown-helper.json")));
	}

	private long id(String sql) {
		return this.jdbc.sql(sql).query(Long.class).single();
	}

}
