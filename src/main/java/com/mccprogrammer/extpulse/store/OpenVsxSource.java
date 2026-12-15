package com.mccprogrammer.extpulse.store;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Open VSX, through its documented REST API. External IDs look like
 * {@code MCCProgrammer/diff-checker} (namespace, then extension name).
 */
@Component
class OpenVsxSource implements StoreSource {

	// Open VSX keeps the files of each version on another host and redirects there.
	private static final List<String> FILE_DOMAINS = List.of("openvsx.eclipsecontent.org");

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final RestClient http;

	private final String baseUrl;

	OpenVsxSource(StoreProperties properties) {
		this.http = StoreHttp.client(properties.openVsxUrl(), properties);
		this.baseUrl = properties.openVsxUrl().toString();
	}

	@Override
	public Store store() {
		return Store.OPEN_VSX;
	}

	@Override
	public List<DiscoveredListing> discover(String publisher) {
		Namespace namespace;
		try {
			namespace = this.http.get().uri("/api/{namespace}", publisher).retrieve().body(Namespace.class);
		}
		catch (HttpClientErrorException.NotFound ex) {
			return List.of();
		}
		catch (RestClientException ex) {
			throw new StoreException(store(), "namespace " + publisher + " failed", ex);
		}
		if (namespace == null || namespace.extensions() == null) {
			return List.of();
		}
		// The namespace lists names only; the display name needs one call per extension.
		return namespace.extensions()
			.keySet()
			.stream()
			.map(name -> extension(publisher, name))
			.map(extension -> new DiscoveredListing(store(), extension.namespace() + "/" + extension.name(),
					DiscoveredListing.vsCodeExtensionKey(extension.namespace(), extension.name()),
					extension.displayName(),
					this.baseUrl + "/extension/" + extension.namespace() + "/" + extension.name()))
			.toList();
	}

	@Override
	public ListingStats fetchStats(String externalId) {
		String[] parts = namespaceAndName(externalId);
		return stats(extension(parts[0], parts[1]));
	}

	@Override
	public ListingProfile fetchProfile(String externalId) {
		String[] parts = namespaceAndName(externalId);
		Extension extension = extension(parts[0], parts[1]);
		return new ListingProfile((extension.displayName() != null) ? extension.displayName() : extension.name(),
				(extension.namespaceDisplayName() != null) ? extension.namespaceDisplayName() : extension.namespace(),
				this.baseUrl + "/extension/" + extension.namespace() + "/" + extension.name(), stats(extension));
	}

	/** The extension's tags and categories, and its latest version's package.json. */
	@Override
	public Optional<ListingFeatures> fetchFeatures(String externalId) {
		String[] parts = namespaceAndName(externalId);
		Extension extension = extension(parts[0], parts[1]);
		String manifestUrl = (extension.files() != null) ? extension.files().get("manifest") : null;
		if (manifestUrl == null) {
			throw new StoreException(store(), externalId + " has no package.json");
		}
		try {
			return Optional.of(ListingFeatures.of(extension.version(),
					(extension.timestamp() != null) ? LocalDate.ofInstant(extension.timestamp(), ZoneOffset.UTC) : null,
					extension.categories(), extension.tags(), JSON.readTree(Manifests.read(this.http, store(),
							URI.create(this.baseUrl), URI.create(manifestUrl), FILE_DOMAINS))));
		}
		catch (RestClientException | JacksonException | IllegalArgumentException ex) {
			throw new StoreException(store(), "package.json of " + externalId + " failed", ex);
		}
	}

	private static ListingStats stats(Extension extension) {
		BigDecimal ratingAvg = (extension.averageRating() != null) ? BigDecimal.valueOf(extension.averageRating())
				: null;
		return new ListingStats(orZero(extension.downloadCount()), ratingAvg, (int) orZero(extension.reviewCount()),
				extension.version());
	}

	/**
	 * Open VSX reviews have no ID, and a user can leave one review per extension, so the
	 * author ({@code github:login}) identifies the review. There are no publisher
	 * replies.
	 */
	@Override
	public List<StoreReview> fetchReviews(String externalId) {
		String[] parts = namespaceAndName(externalId);
		Reviews reviews;
		try {
			reviews = this.http.get()
				.uri("/api/{namespace}/{name}/reviews", parts[0], parts[1])
				.retrieve()
				.body(Reviews.class);
		}
		catch (HttpClientErrorException.NotFound ex) {
			throw new ListingNotFoundException(store(), externalId);
		}
		catch (RestClientException ex) {
			throw new StoreException(store(), "reviews of " + externalId + " failed", ex);
		}
		if (reviews == null || reviews.reviews() == null) {
			return List.of();
		}
		return reviews.reviews()
			.stream()
			.map((review) -> new StoreReview(review.user().provider() + ":" + review.user().loginName(),
					review.rating(), (review.comment() == null || review.comment().isBlank()) ? null : review.comment(),
					review.user().loginName(), null, review.timestamp(), null))
			.toList();
	}

	private static String[] namespaceAndName(String externalId) {
		String[] parts = externalId.split("/", -1);
		if (parts.length != 2 || parts[0].isBlank() || parts[1].isBlank()) {
			throw new IllegalArgumentException("Not an Open VSX ID (namespace/name): " + externalId);
		}
		return parts;
	}

	private Extension extension(String namespace, String name) {
		Extension extension;
		try {
			extension = this.http.get()
				.uri("/api/{namespace}/{name}", namespace, name)
				.retrieve()
				.body(Extension.class);
		}
		catch (HttpClientErrorException.NotFound ex) {
			throw new ListingNotFoundException(store(), namespace + "/" + name);
		}
		catch (RestClientException ex) {
			throw new StoreException(store(), "extension " + namespace + "/" + name + " failed", ex);
		}
		if (extension == null) {
			throw new StoreException(store(), "extension " + namespace + "/" + name + " returned an empty body");
		}
		return extension;
	}

	/** The order Open VSX's website shows, by relevance. */
	@Override
	public Optional<SearchResults> search(String term) {
		Search search;
		try {
			search = this.http.get()
				.uri("/api/-/search?query={term}&size={size}&sortBy=relevance&sortOrder=desc", term,
						SearchResults.PAGE_SIZE)
				.retrieve()
				.body(Search.class);
		}
		catch (RestClientException ex) {
			throw new StoreException(store(), "search " + term + " failed", ex);
		}
		if (search == null) {
			throw new StoreException(store(), "search " + term + " returned an empty body");
		}
		List<SearchHit> hits = (search.extensions() == null) ? List.of()
				: search.extensions()
					.stream()
					.map((extension) -> new SearchHit(extension.namespace() + "/" + extension.name(),
							(extension.displayName() != null) ? extension.displayName() : extension.name(),
							extension.namespace(), orZero(extension.downloadCount())))
					.toList();
		return Optional.of(new SearchResults((search.totalSize() != null) ? search.totalSize() : hits.size(), hits));
	}

	private static long orZero(Number value) {
		return (value != null) ? value.longValue() : 0;
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record Search(Long totalSize, List<Extension> extensions) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record Namespace(Map<String, String> extensions) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record Reviews(List<Review> reviews) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record Review(String comment, int rating, Instant timestamp, User user) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record User(String loginName, String provider) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record Extension(String namespace, String namespaceDisplayName, String name, String displayName, String version,
			Long downloadCount, Double averageRating, Integer reviewCount, List<String> categories, List<String> tags,
			Instant timestamp, Map<String, String> files) {
	}

}
