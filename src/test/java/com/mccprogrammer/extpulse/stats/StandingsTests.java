package com.mccprogrammer.extpulse.stats;

import java.time.LocalDate;
import java.time.ZoneId;

import com.mccprogrammer.extpulse.TestAccounts;
import com.mccprogrammer.extpulse.TestcontainersConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Where an extension stands among its competitors, over rows written to the database. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class StandingsTests {

	private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Europe/Lisbon"));

	@Autowired
	private MockMvc mvc;

	@Autowired
	private JdbcClient jdbc;

	private String token;

	private long extension;

	private long marketplace;

	@BeforeEach
	void markifyAndItsListings() throws Exception {
		this.jdbc.sql("DELETE FROM users").update();
		this.token = TestAccounts.tokenFor(this.mvc, "miguel@example.com");
		long publisher = id("INSERT INTO publishers (user_id, name) VALUES (%d, 'MCCProgrammer') RETURNING id"
			.formatted(TestAccounts.idOf(this.jdbc, "miguel@example.com")));
		this.extension = id("INSERT INTO extensions (publisher_id, display_name) VALUES (%d, 'Markify') RETURNING id"
			.formatted(publisher));
		this.marketplace = id("""
				INSERT INTO listings (extension_id, store, external_id, url)
				VALUES (%d, 'VS_MARKETPLACE', 'MCCProgrammer.markify', 'https://m/markify') RETURNING id"""
			.formatted(this.extension));
		// Markify: 2,000 today, 1,900 a week ago, 1,600 a month ago.
		snapshot("snapshots", "listing_id", this.marketplace, 30, 1600);
		snapshot("snapshots", "listing_id", this.marketplace, 7, 1900);
		snapshot("snapshots", "listing_id", this.marketplace, 0, 2000);
	}

	@Test
	void noCompetitorsNoStandings() throws Exception {
		get("/api/extensions/" + this.extension + "/competitors").andExpect(jsonPath("$", empty()));
	}

	@Test
	void eachStoreRanksByInstallsAndByTheLastWeeksGain() throws Exception {
		// Bigger but slower; smaller and new (no week of numbers yet).
		long big = competitor("VS_MARKETPLACE", "big.one", "Big One", "Big Co");
		snapshot("competitor_snapshots", "competitor_id", big, 30, 9000);
		snapshot("competitor_snapshots", "competitor_id", big, 7, 9900);
		snapshot("competitor_snapshots", "competitor_id", big, 0, 9950);
		long fresh = competitor("VS_MARKETPLACE", "fresh.one", "Fresh One", null);
		snapshot("competitor_snapshots", "competitor_id", fresh, 0, 300);
		// Only on Open VSX, where Markify isn't.
		long elsewhere = competitor("OPEN_VSX", "else/where", "Elsewhere", "Else");
		snapshot("competitor_snapshots", "competitor_id", elsewhere, 0, 50);

		get("/api/extensions/" + this.extension + "/competitors").andExpect(status().isOk())
			.andExpect(jsonPath("$[*].store").value(contains("VS_MARKETPLACE", "OPEN_VSX")))
			.andExpect(jsonPath("$[0].entries[*].name").value(contains("Big One", "Markify", "Fresh One")))
			.andExpect(jsonPath("$[0].installsRank").value(2))
			.andExpect(jsonPath("$[0].growthRank").value(1))
			.andExpect(jsonPath("$[0].growthCount").value(2))
			.andExpect(jsonPath("$[0].entries[1].weekGain").value(100))
			.andExpect(jsonPath("$[0].entries[1].monthGain").value(400))
			.andExpect(jsonPath("$[0].entries[1].you").value(true))
			.andExpect(jsonPath("$[0].entries[2].weekGain").doesNotExist())
			.andExpect(jsonPath("$[1].installsRank").doesNotExist())
			.andExpect(jsonPath("$[1].entries[*].name").value(contains("Elsewhere")));

		this.mvc
			.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
				.get("/app/extensions/{id}", this.extension)
				.session(TestAccounts.signIn(this.mvc, "miguel@example.com")))
			.andExpect(content()
				.string(allOf(containsString("#2 of 3 by installs · #1 of 2 by installs gained in the last 7 days"),
						containsString("You have no numbers on this store yet"), containsString("Big Co"),
						containsString(">You</span>"), containsString("9,950"), containsString("Add competitor"))));
	}

	@Test
	void anotherAccountsStandingsLookMissing() throws Exception {
		String other = TestAccounts.tokenFor(this.mvc, "someone@example.com");

		this.mvc
			.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
				.get("/api/extensions/{id}/competitors", this.extension)
				.header("Authorization", "Bearer " + other))
			.andExpect(status().isNotFound());
	}

	private org.springframework.test.web.servlet.ResultActions get(String path) throws Exception {
		return this.mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path)
			.header("Authorization", "Bearer " + this.token));
	}

	private long competitor(String store, String externalId, String name, String publisher) {
		return this.jdbc.sql("""
				INSERT INTO competitors (extension_id, store, external_id, display_name, publisher, url)
				VALUES (:extension, :store, :externalId, :name, :publisher, 'https://example.com') RETURNING id""")
			.param("extension", this.extension)
			.param("store", store)
			.param("externalId", externalId)
			.param("name", name)
			.param("publisher", publisher, java.sql.Types.VARCHAR)
			.query(Long.class)
			.single();
	}

	private void snapshot(String table, String column, long id, int daysAgo, long installs) {
		this.jdbc.sql("INSERT INTO %s (%s, taken_on, installs) VALUES (:id, :day, :installs)".formatted(table, column))
			.param("id", id)
			.param("day", TODAY.minusDays(daysAgo))
			.param("installs", installs)
			.update();
	}

	private long id(String sql) {
		return this.jdbc.sql(sql).query(Long.class).single();
	}

}
