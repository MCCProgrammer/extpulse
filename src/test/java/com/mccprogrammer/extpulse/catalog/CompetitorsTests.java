package com.mccprogrammer.extpulse.catalog;

import java.time.LocalDate;
import java.time.ZoneId;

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
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Following competitors through the API and the page, with the real store adapters
 * pointed at WireMock.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = "extpulse.collection.cron=-")
@AutoConfigureMockMvc
class CompetitorsTests {

	private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Europe/Lisbon"));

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
	void anExtensionOnTheMarketplace() throws Exception {
		this.jdbc.sql("DELETE FROM users").update();
		this.token = TestAccounts.tokenFor(this.mvc, "miguel@example.com");
		long publisher = id("INSERT INTO publishers (user_id, name) VALUES (%d, 'MCCProgrammer') RETURNING id"
			.formatted(TestAccounts.idOf(this.jdbc, "miguel@example.com")));
		this.extension = id(
				"INSERT INTO extensions (publisher_id, display_name) VALUES (%d, 'Java Helper') RETURNING id"
					.formatted(publisher));
		id("""
				INSERT INTO listings (extension_id, store, external_id)
				VALUES (%d, 'OPEN_VSX', 'MCCProgrammer/java-helper') RETURNING id""".formatted(this.extension));
		stores.stubFor(WireMock.get("/api/redhat/java")
			.willReturn(aResponse().withHeader("Content-Type", "application/json")
				.withBodyFile("open-vsx/redhat-java.json")));
		stores.stubFor(WireMock.get("/api/nobody/nothing")
			.willReturn(aResponse().withStatus(404)
				.withHeader("Content-Type", "application/json")
				.withBodyFile("open-vsx/not-found.json")));
	}

	@Test
	void aCompetitorIsNamedFromItsStoreAndGetsTodaysNumbers() throws Exception {
		add("OPEN_VSX", "https://open-vsx.org/extension/redhat/java").andExpect(status().isCreated())
			.andExpect(jsonPath("$.displayName").value("Language Support for Java(TM) by Red Hat"))
			.andExpect(jsonPath("$.publisher").value("Red Hat"))
			.andExpect(jsonPath("$.externalId").value("redhat/java"))
			.andExpect(jsonPath("$.url").value(stores.baseUrl() + "/extension/redhat/java"));

		assertThat(this.jdbc.sql("SELECT taken_on, installs FROM competitor_snapshots").query().singleRow())
			.containsEntry("installs", 46993751L)
			.containsEntry("taken_on", java.sql.Date.valueOf(TODAY));
		// Once per extension.
		add("OPEN_VSX", "redhat.java").andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("Language Support for Java(TM) by Red Hat is already a competitor"));
	}

	@Test
	void notOneOfMineNorAnUnknownOneNorTooMany() throws Exception {
		add("OPEN_VSX", "MCCProgrammer/java-helper").andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.detail").value("MCCProgrammer/java-helper is one of your own listings"));
		add("OPEN_VSX", "nobody/nothing").andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value("Open VSX has no listing nobody/nothing"));
		add("OPEN_VSX", "not-an-id").andExpect(status().isBadRequest());

		for (int i = 0; i < Competitors.MAX_PER_EXTENSION; i++) {
			competitor("someone/c" + i);
		}
		add("OPEN_VSX", "redhat/java").andExpect(status().isConflict());
	}

	@Test
	void onlyTheOwnerAddsOrRemoves() throws Exception {
		String other = TestAccounts.tokenFor(this.mvc, "someone@example.com");
		long competitor = competitor("someone/thing");

		this.mvc
			.perform(post("/api/extensions/{id}/competitors", this.extension).header("Authorization", "Bearer " + other)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"store\":\"OPEN_VSX\",\"idOrAddress\":\"redhat/java\"}"))
			.andExpect(status().isNotFound());
		this.mvc.perform(delete("/api/competitors/{id}", competitor).header("Authorization", "Bearer " + other))
			.andExpect(status().isNotFound());
		this.mvc.perform(delete("/api/competitors/{id}", competitor).header("Authorization", "Bearer " + this.token))
			.andExpect(status().isNoContent());
		assertThat(this.jdbc.sql("SELECT count(*) FROM competitors").query(Long.class).single()).isZero();
	}

	@Test
	void thePageFormsAddAndRemove() throws Exception {
		MockHttpSession session = TestAccounts.signIn(this.mvc, "miguel@example.com");

		this.mvc
			.perform(post("/app/extensions/{id}/competitors", this.extension).session(session)
				.with(csrf())
				.param("store", "OPEN_VSX")
				.param("idOrAddress", "redhat/java"))
			.andExpect(redirectedUrl("/app/extensions/" + this.extension + "#competitors"))
			.andExpect(flash().attribute("notice", "Following Language Support for Java(TM) by Red Hat on Open VSX."));
		this.mvc
			.perform(post("/app/extensions/{id}/competitors", this.extension).session(session)
				.with(csrf())
				.param("store", "OPEN_VSX")
				.param("idOrAddress", ""))
			.andExpect(flash().attribute("error", "Choose a store and paste the competitor's ID or page address."));
		this.mvc
			.perform(post("/app/extensions/{id}/competitors", this.extension).session(session)
				.with(csrf())
				.param("store", "OPEN_VSX")
				.param("idOrAddress", "nobody/nothing"))
			.andExpect(flash().attribute("error", "Open VSX has no listing nobody/nothing"));

		long competitor = this.jdbc.sql("SELECT id FROM competitors").query(Long.class).single();
		this.mvc
			.perform(post("/app/extensions/{id}/competitors/{c}/remove", this.extension, competitor).session(session)
				.with(csrf()))
			.andExpect(flash().attribute("notice", "Competitor removed."));
		this.mvc
			.perform(post("/app/extensions/{id}/competitors/{c}/remove", this.extension, competitor).session(session)
				.with(csrf()))
			.andExpect(flash().attribute("error", "You have no competitor " + competitor));
	}

	private ResultActions add(String store, String idOrAddress) throws Exception {
		return this.mvc.perform(
				post("/api/extensions/{id}/competitors", this.extension).header("Authorization", "Bearer " + this.token)
					.contentType(MediaType.APPLICATION_JSON)
					.content("{\"store\":\"%s\",\"idOrAddress\":\"%s\"}".formatted(store, idOrAddress)));
	}

	private long competitor(String externalId) {
		return id("""
				INSERT INTO competitors (extension_id, store, external_id, display_name, url)
				VALUES (%d, 'OPEN_VSX', '%s', '%s', 'https://example.com') RETURNING id""".formatted(this.extension,
				externalId, externalId));
	}

	private long id(String sql) {
		return this.jdbc.sql(sql).query(Long.class).single();
	}

}
