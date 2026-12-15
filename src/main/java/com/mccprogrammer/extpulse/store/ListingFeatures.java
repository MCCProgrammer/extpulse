package com.mccprogrammer.extpulse.store;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import tools.jackson.databind.JsonNode;

/**
 * What a VS Code extension declares: its store listing's categories and tags, and what
 * its package.json contributes. It says what an extension offers, not how well.
 *
 * @param updatedOn the day its latest version was published
 * @param commands the commands' titles; a title the extension translates elsewhere
 * ({@code %command.title%}) is made from the command's ID instead
 * @param settings the settings it adds
 * @param themes colour, file icon and product icon themes
 * @param views views in the side bar and panels
 */
public record ListingFeatures(String version, LocalDate updatedOn, List<String> categories, List<String> tags,
		List<String> commands, int settings, int keybindings, int languages, int snippets, int themes, int views) {

	/** Features from a listing's categories and tags and its package.json. */
	static ListingFeatures of(String version, LocalDate updatedOn, List<String> categories, List<String> tags,
			JsonNode manifest) {
		JsonNode contributes = manifest.path("contributes");
		return new ListingFeatures(version, updatedOn, distinct(categories), publicTags(tags), commands(contributes),
				settings(contributes.path("configuration")), contributes.path("keybindings").size(),
				contributes.path("languages").size(), contributes.path("snippets").size(),
				contributes.path("themes").size() + contributes.path("iconThemes").size()
						+ contributes.path("productIconThemes").size(),
				views(contributes.path("views")));
	}

	// The Marketplace adds tags of its own, such as __web_extension; people don't see
	// them.
	private static List<String> publicTags(List<String> tags) {
		return distinct((tags == null) ? List.of() : tags.stream().filter((tag) -> !tag.startsWith("__")).toList());
	}

	private static List<String> distinct(List<String> values) {
		if (values == null) {
			return List.of();
		}
		Set<String> seen = new LinkedHashSet<>();
		values.stream().map(String::strip).filter((value) -> !value.isEmpty()).forEach(seen::add);
		return List.copyOf(seen);
	}

	private static List<String> commands(JsonNode contributes) {
		List<JsonNode> commands = contributes.path("commands").valueStream().toList();
		List<String> ids = commands.stream().map((command) -> command.path("command").asString("")).toList();
		String prefix = commonPrefix(ids);
		List<String> titles = new ArrayList<>();
		for (JsonNode command : commands) {
			String title = command.path("title").asString("").strip();
			boolean translated = title.isEmpty() || (title.startsWith("%") && title.endsWith("%"));
			String id = command.path("command").asString("");
			titles.add(translated ? fromId(id.substring(Math.min(prefix.length(), id.length()))) : title);
		}
		return List.copyOf(new LinkedHashSet<>(titles));
	}

	/** "markdown.extension." for markdown.extension.toc.create and .toc.update. */
	static String commonPrefix(List<String> ids) {
		if (ids.isEmpty()) {
			return "";
		}
		String prefix = ids.getFirst();
		for (String id : ids) {
			while (!id.startsWith(prefix)) {
				prefix = prefix.substring(0, prefix.length() - 1);
			}
		}
		int lastDot = prefix.lastIndexOf('.');
		if (ids.size() == 1) {
			// One command: drop the extension's part, the first segment.
			int firstDot = prefix.indexOf('.');
			return (firstDot > 0) ? prefix.substring(0, firstDot + 1) : "";
		}
		return (lastDot >= 0) ? prefix.substring(0, lastDot + 1) : "";
	}

	/** "toc.addSecNumbers" becomes "Toc add sec numbers". */
	static String fromId(String id) {
		String words = id.replaceAll("([a-z0-9])([A-Z])", "$1 $2")
			.replaceAll("[._\\-]+", " ")
			.strip()
			.toLowerCase(Locale.ROOT);
		return words.isEmpty() ? id : Character.toUpperCase(words.charAt(0)) + words.substring(1);
	}

	// One object, or a list of them (one per settings section).
	private static int settings(JsonNode configuration) {
		if (configuration.isArray()) {
			return configuration.valueStream().mapToInt((section) -> section.path("properties").size()).sum();
		}
		return configuration.path("properties").size();
	}

	// An object of containers, each a list of views.
	private static int views(JsonNode views) {
		return views.valueStream().mapToInt(JsonNode::size).sum();
	}

}
