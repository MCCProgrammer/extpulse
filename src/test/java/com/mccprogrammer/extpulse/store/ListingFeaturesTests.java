package com.mccprogrammer.extpulse.store;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class ListingFeaturesTests {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@Test
	void countsWhatThePackageJsonContributes() {
		ListingFeatures features = ListingFeatures.of("1.0.0", LocalDate.parse("2026-12-01"), List.of("Other", "Other"),
				List.of("markdown", "__ext_md", " "), JSON.readTree("""
						{"contributes": {
						  "commands": [{"command": "x.a", "title": "Do A"}, {"command": "x.b", "title": ""}],
						  "configuration": {"properties": {"x.one": {}, "x.two": {}, "x.three": {}}},
						  "productIconThemes": [{}],
						  "views": {"explorer": [{}, {}]}
						}}"""));

		assertThat(features.categories()).containsExactly("Other");
		assertThat(features.tags()).containsExactly("markdown");
		assertThat(features.commands()).containsExactly("Do A", "B");
		assertThat(features.settings()).isEqualTo(3);
		assertThat(features.themes()).isEqualTo(1);
		assertThat(features.views()).isEqualTo(2);
		assertThat(features.keybindings()).isZero();
	}

	@Test
	void aManifestWithoutContributionsHasNone() {
		ListingFeatures features = ListingFeatures.of(null, null, null, null, JSON.readTree("{}"));

		assertThat(features.commands()).isEmpty();
		assertThat(features.tags()).isEmpty();
		assertThat(features.categories()).isEmpty();
		assertThat(features.settings()).isZero();
	}

	@Test
	void translatedTitlesAreMadeFromTheCommandId() {
		assertThat(ListingFeatures.commonPrefix(List.of("md.ext.toc.create", "md.ext.toc.update", "md.ext.print")))
			.isEqualTo("md.ext.");
		assertThat(ListingFeatures.commonPrefix(List.of("markify.convert"))).isEqualTo("markify.");
		assertThat(ListingFeatures.commonPrefix(List.of("convert"))).isEmpty();
		assertThat(ListingFeatures.commonPrefix(List.of())).isEmpty();
		assertThat(ListingFeatures.fromId("toc.addSecNumbers")).isEqualTo("Toc add sec numbers");
		assertThat(ListingFeatures.fromId("print_to-html")).isEqualTo("Print to html");
		assertThat(ListingFeatures.fromId("...")).isEqualTo("...");
	}

}
