package com.mccprogrammer.extpulse.stats;

import java.time.LocalDate;
import java.time.ZoneId;

import com.mccprogrammer.extpulse.TestAccounts;
import com.mccprogrammer.extpulse.TestcontainersConfiguration;
import com.mccprogrammer.extpulse.stats.SearchPositions.Position;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Where an extension comes up for its search terms, over rows written to the database.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class SearchPositionsTests {

	private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Europe/Lisbon"));

	private static final String TOP = """
			[{"externalId": "bierner.github-markdown-preview", "displayName": "GitHub Markdown Preview",
			  "publisher": "Matt Bierner", "installs": 821554},
			 {"externalId": "someone.rival", "displayName": "Rival", "publisher": "Someone", "installs": 5000},
			 {"externalId": "mccprogrammer.markify", "displayName": "Markify", "publisher": "MCCProgrammer",
			  "installs": 2000}]""";

	@Autowired
	private MockMvc mvc;

	@Autowired
	private JdbcClient jdbc;

	private String token;

	private long extension;

	@BeforeEach
	void markifyOnTheMarketplace() throws Exception {
		this.jdbc.sql("DELETE FROM users").update();
		this.token = TestAccounts.tokenFor(this.mvc, "miguel@example.com");
		long publisher = id("INSERT INTO publishers (user_id, name) VALUES (%d, 'MCCProgrammer') RETURNING id"
			.formatted(TestAccounts.idOf(this.jdbc, "miguel@example.com")));
		this.extension = id("INSERT INTO extensions (publisher_id, display_name) VALUES (%d, 'Markify') RETURNING id"
			.formatted(publisher));
		id("""
				INSERT INTO listings (extension_id, store, external_id)
				VALUES (%d, 'VS_MARKETPLACE', 'MCCProgrammer.markify') RETURNING id""".formatted(this.extension));
		id("""
				INSERT INTO competitors (extension_id, store, external_id, display_name, url)
				VALUES (%d, 'VS_MARKETPLACE', 'Someone.Rival', 'Rival', 'https://example.com') RETURNING id"""
			.formatted(this.extension));
	}

	@Test
	void noTermsNoPositions() throws Exception {
		api().andExpect(jsonPath("$", empty()));
		page().andExpect(content().string(allOf(containsString("Follow the words people would type"),
				containsString("Follow term"), not(containsString("Who comes first")))));
	}

	@Test
	void todayAgainstAWeekAgoAndTheBestOfTheMonth() throws Exception {
		long climbing = term("markdown");
		rank(climbing, 40, 9, 9000, "[]");
		rank(climbing, 7, 6, 9000, "[]");
		rank(climbing, 0, 3, 9500, TOP);
		long fresh = term("export");
		rank(fresh, 0, null, 120, "[]");

		api().andExpect(status().isOk())
			.andExpect(jsonPath("$[*].term").value(contains("export", "markdown")))
			.andExpect(jsonPath("$[0].position").doesNotExist())
			.andExpect(jsonPath("$[0].weekTakenOn").doesNotExist())
			.andExpect(jsonPath("$[1].position").value(3))
			.andExpect(jsonPath("$[1].weekPosition").value(6))
			.andExpect(jsonPath("$[1].change").value(3))
			.andExpect(jsonPath("$[1].movement").value("▲ 3"))
			.andExpect(jsonPath("$[1].bestThisMonth").value(3))
			.andExpect(jsonPath("$[1].results").value(9500))
			.andExpect(jsonPath("$[1].top[*].position").value(contains(1, 2, 3)))
			.andExpect(jsonPath("$[1].top[*].competitor").value(contains(false, true, false)))
			.andExpect(jsonPath("$[1].top[*].you").value(contains(false, false, true)));
		page().andExpect(
				content().string(allOf(containsString("#3"), containsString("of 9,500 results"), containsString("▲ 3"),
						containsString("Not in the first 100"), containsString("Matt Bierner · 821,554 installs"),
						containsString(">Competitor</span>"), containsString("Who comes first"), containsString("Follow term"))));
	}

	@Test
	void aTermNotYetSearched() throws Exception {
		term("markdown");

		page().andExpect(content().string(containsString("Not searched yet")));
	}

	@Test
	void anExtensionOnlyOnTheChromeWebStoreCannotFollowSearches() throws Exception {
		this.jdbc.sql("UPDATE listings SET store = 'CHROME_WEB_STORE' WHERE extension_id = :extension")
			.param("extension", this.extension)
			.update();

		page().andExpect(content().string(containsString("this extension isn't on either")));
	}

	@Test
	void anotherAccountsPositionsLookMissing() throws Exception {
		String other = TestAccounts.tokenFor(this.mvc, "someone@example.com");

		this.mvc
			.perform(get("/api/extensions/{id}/search-positions", this.extension).header("Authorization",
					"Bearer " + other))
			.andExpect(status().isNotFound());
	}

	@Test
	void movementBetweenTheFirst100AndBeyond() {
		assertThat(position(null, null, null).movement()).isNull();
		assertThat(position(TODAY, 5, null).movement()).isNull();
		assertThat(position(TODAY, 5, 5).movement()).isEqualTo("Same");
		assertThat(position(TODAY, 8, 5).movement()).isEqualTo("▼ 3");
		assertThat(position(TODAY, 8, 5).trend()).isEqualTo("down");
		assertThat(position(TODAY, 5, 5).trend()).isEqualTo("same");
		assertThat(position(TODAY, null, 5).movement()).isEqualTo("▼ out of the first 100");
		assertThat(position(TODAY, null, 5).change()).isNull();
		assertThat(position(TODAY, 5, -1).movement()).isEqualTo("▲ into the first 100");
		assertThat(position(TODAY, null, -1).movement()).isEqualTo("Same");
		assertThat(position(TODAY, null, null).trend()).isNull();
	}

	// weekPosition -1: a search a week before that didn't find the extension; null: none.
	private static Position position(LocalDate takenOn, Integer position, Integer weekPosition) {
		LocalDate weekTakenOn = (weekPosition == null) ? null : TODAY.minusDays(7);
		Integer week = (weekPosition == null || weekPosition == -1) ? null : weekPosition;
		return new Position(1, com.mccprogrammer.extpulse.store.Store.VS_MARKETPLACE, "markdown", takenOn, position,
				100L, weekTakenOn, week, position, java.util.List.of());
	}

	private ResultActions api() throws Exception {
		return this.mvc.perform(get("/api/extensions/{id}/search-positions", this.extension).header("Authorization",
				"Bearer " + this.token));
	}

	private ResultActions page() throws Exception {
		return this.mvc
			.perform(get("/app/extensions/{id}", this.extension)
				.session(TestAccounts.signIn(this.mvc, "miguel@example.com")))
			.andExpect(status().isOk());
	}

	private long term(String term) {
		return id(
				"INSERT INTO search_terms (extension_id, store, term) VALUES (%d, 'VS_MARKETPLACE', '%s') RETURNING id"
					.formatted(this.extension, term));
	}

	private void rank(long term, int daysAgo, Integer position, long results, String top) {
		this.jdbc.sql("""
				INSERT INTO search_ranks (search_term_id, taken_on, position, results, top)
				VALUES (:term, :day, :position, :results, CAST(:top AS jsonb))""")
			.param("term", term)
			.param("day", TODAY.minusDays(daysAgo))
			.param("position", position, java.sql.Types.INTEGER)
			.param("results", results)
			.param("top", top)
			.update();
	}

	private long id(String sql) {
		return this.jdbc.sql(sql).query(Long.class).single();
	}

}
