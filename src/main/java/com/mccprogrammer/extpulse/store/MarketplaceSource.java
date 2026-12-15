package com.mccprogrammer.extpulse.store;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * The VS Code Marketplace, through its {@code extensionquery} API. The API is public but
 * not officially documented, so the version it answers with is pinned. External IDs look
 * like {@code MCCProgrammer.diff-checker}.
 */
@Component
class MarketplaceSource implements StoreSource {

	private static final String API_VERSION = "application/json;api-version=7.2-preview.1";

	// Query flags: the latest version only, with its statistics.
	private static final int INCLUDE_VERSIONS = 0x1;

	private static final int INCLUDE_CATEGORIES_AND_TAGS = 0x4;

	private static final int INCLUDE_STATISTICS = 0x100;

	private static final int INCLUDE_LATEST_VERSION_ONLY = 0x200;

	private static final int FLAGS = INCLUDE_VERSIONS | INCLUDE_STATISTICS | INCLUDE_LATEST_VERSION_ONLY;

	// Comparing features also needs the listing's categories and tags.
	private static final int FEATURE_FLAGS = FLAGS | INCLUDE_CATEGORIES_AND_TAGS;

	private static final JsonMapper JSON = JsonMapper.builder().build();

	// The Marketplace keeps each publisher's files on {publisher}.gallery.vsassets.io and
	// redirects there.
	private static final List<String> FILE_DOMAINS = List.of("gallery.vsassets.io", "gallerycdn.vsassets.io");

	// Filter types: one extension by "publisher.name", or every extension of a publisher.
	private static final int BY_EXTENSION_NAME = 7;

	private static final int BY_PUBLISHER_NAME = 18;

	// A search as VS Code's Extensions view sends it: VS Code extensions only, matching
	// the text, without unpublished ones (flag 4096), in order of relevance.
	private static final int BY_TARGET = 8;

	private static final int BY_SEARCH_TEXT = 10;

	private static final int EXCLUDING_FLAGS = 12;

	private static final String VS_CODE = "Microsoft.VisualStudio.Code";

	private static final String UNPUBLISHED = "4096";

	// Enough for any publisher we know of; paging comes when one has more.
	private static final int PUBLISHER_PAGE_SIZE = 100;

	// The newest reviews first. The default filter: 1 would leave out ratings without
	// text.
	private static final int REVIEWS_PAGE_SIZE = 100;

	private final RestClient http;

	private final String baseUrl;

	MarketplaceSource(StoreProperties properties) {
		this.http = StoreHttp.client(properties.marketplaceUrl(), properties);
		this.baseUrl = properties.marketplaceUrl().toString();
	}

	@Override
	public Store store() {
		return Store.VS_MARKETPLACE;
	}

	@Override
	public List<DiscoveredListing> discover(String publisher) {
		return query(BY_PUBLISHER_NAME, publisher, PUBLISHER_PAGE_SIZE).stream().map(extension -> {
			String publisherName = extension.publisher().publisherName();
			String externalId = publisherName + "." + extension.extensionName();
			return new DiscoveredListing(store(), externalId,
					DiscoveredListing.vsCodeExtensionKey(publisherName, extension.extensionName()),
					extension.displayName(), this.baseUrl + "/items?itemName=" + externalId);
		}).toList();
	}

	@Override
	public ListingStats fetchStats(String externalId) {
		return stats(extension(externalId));
	}

	@Override
	public ListingProfile fetchProfile(String externalId) {
		Extension extension = extension(externalId);
		Publisher publisher = extension.publisher();
		String publisherName = (publisher == null) ? null
				: (publisher.displayName() != null) ? publisher.displayName() : publisher.publisherName();
		return new ListingProfile(extension.displayName(), publisherName,
				this.baseUrl + "/items?itemName=" + externalId, stats(extension));
	}

	/** The listing's tags and categories, and the latest version's package.json. */
	@Override
	public Optional<ListingFeatures> fetchFeatures(String externalId) {
		Extension extension = query(BY_EXTENSION_NAME, externalId, 1, FEATURE_FLAGS).stream()
			.findFirst()
			.orElseThrow(() -> new ListingNotFoundException(store(), externalId));
		URI manifestUrl = UriComponentsBuilder.fromUriString(this.baseUrl)
			.path("/_apis/public/gallery/publisher/{publisher}/extension/{name}/latest/assetbyname/"
					+ "Microsoft.VisualStudio.Code.Manifest")
			.buildAndExpand(extension.publisher().publisherName(), extension.extensionName())
			.encode()
			.toUri();
		try {
			String manifest = Manifests.read(this.http, store(), URI.create(this.baseUrl), manifestUrl, FILE_DOMAINS);
			return Optional.of(ListingFeatures.of(
					extension.latestVersion(), (extension.lastUpdated() != null)
							? LocalDate.ofInstant(extension.lastUpdated(), ZoneOffset.UTC) : null,
					extension.categories(), extension.tags(), JSON.readTree(manifest)));
		}
		catch (RestClientException | JacksonException ex) {
			throw new StoreException(store(), "package.json of " + externalId + " failed", ex);
		}
	}

	private Extension extension(String externalId) {
		return query(BY_EXTENSION_NAME, externalId, 1).stream()
			.findFirst()
			.orElseThrow(() -> new ListingNotFoundException(store(), externalId));
	}

	private static ListingStats stats(Extension extension) {
		// A statistic is missing, not zero, while nobody has rated or installed yet.
		BigDecimal ratingAvg = extension.statistic("averagerating") != null
				? BigDecimal.valueOf(extension.statistic("averagerating")) : null;
		return new ListingStats(extension.statisticOrZero("install"), ratingAvg,
				(int) extension.statisticOrZero("ratingcount"), extension.latestVersion());
	}

	/** The order VS Code's Extensions view and the Marketplace's search show. */
	@Override
	public Optional<SearchResults> search(String term) {
		Result result = result(List.of(new Criterion(BY_TARGET, VS_CODE), new Criterion(BY_SEARCH_TEXT, term),
				new Criterion(EXCLUDING_FLAGS, UNPUBLISHED)), SearchResults.PAGE_SIZE, FLAGS, "search " + term);
		List<SearchHit> hits = result.extensionsOrEmpty().stream().map((extension) -> {
			Publisher publisher = extension.publisher();
			return new SearchHit(publisher.publisherName() + "." + extension.extensionName(), extension.displayName(),
					(publisher.displayName() != null) ? publisher.displayName() : publisher.publisherName(),
					extension.statisticOrZero("install"));
		}).toList();
		return Optional.of(new SearchResults(result.total().orElse((long) hits.size()), hits));
	}

	@Override
	public List<StoreReview> fetchReviews(String externalId) {
		int dot = externalId.indexOf('.');
		if (dot <= 0 || dot == externalId.length() - 1) {
			throw new IllegalArgumentException("Not a Marketplace ID (publisher.name): " + externalId);
		}
		Reviews reviews;
		try {
			reviews = this.http.get()
				.uri("/_apis/public/gallery/publishers/{publisher}/extensions/{name}/reviews?count={count}",
						externalId.substring(0, dot), externalId.substring(dot + 1), REVIEWS_PAGE_SIZE)
				.header(HttpHeaders.ACCEPT, API_VERSION)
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
			.filter((review) -> !review.isDeleted() && !review.isIgnored())
			.map((review) -> new StoreReview(String.valueOf(review.id()), review.rating(), blankToNull(review.text()),
					review.userDisplayName(), review.productVersion(), review.updatedDate(),
					(review.reply() != null && !review.reply().isDeleted()) ? review.reply().replyText() : null))
			.toList();
	}

	private static String blankToNull(String text) {
		return (text == null || text.isBlank()) ? null : text;
	}

	private List<Extension> query(int filterType, String value, int pageSize) {
		return query(filterType, value, pageSize, FLAGS);
	}

	private List<Extension> query(int filterType, String value, int pageSize, int flags) {
		return result(List.of(new Criterion(filterType, value)), pageSize, flags, "query for " + value)
			.extensionsOrEmpty();
	}

	private Result result(List<Criterion> criteria, int pageSize, int flags, String what) {
		QueryRequest request = new QueryRequest(List.of(new Filter(criteria, 1, pageSize)), flags);
		QueryResponse response;
		try {
			response = send(request);
		}
		catch (ResourceAccessException ex) {
			// The query only reads, but it is a POST. When a kept-alive connection turns
			// out to be closed, the JDK client sends a GET again by itself, never a POST;
			// so a read that failed on the connection gets one more try here.
			try {
				response = send(request);
			}
			catch (RestClientException retryEx) {
				retryEx.addSuppressed(ex);
				throw new StoreException(store(), what + " failed", retryEx);
			}
		}
		catch (RestClientException ex) {
			throw new StoreException(store(), what + " failed", ex);
		}
		if (response == null || response.results() == null || response.results().isEmpty()) {
			throw new StoreException(store(), what + " returned no results block");
		}
		return response.results().getFirst();
	}

	private QueryResponse send(QueryRequest request) {
		return this.http.post()
			.uri("/_apis/public/gallery/extensionquery")
			.header(HttpHeaders.ACCEPT, API_VERSION)
			.contentType(MediaType.APPLICATION_JSON)
			.body(request)
			.retrieve()
			.body(QueryResponse.class);
	}

	record QueryRequest(List<Filter> filters, int flags) {
	}

	record Filter(List<Criterion> criteria, int pageNumber, int pageSize) {
	}

	record Criterion(int filterType, String value) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record QueryResponse(List<Result> results) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record Result(List<Extension> extensions, List<Metadata> resultMetadata) {

		List<Extension> extensionsOrEmpty() {
			return (this.extensions != null) ? this.extensions : List.of();
		}

		/** How many extensions match in all, which the search answers with. */
		Optional<Long> total() {
			if (this.resultMetadata == null) {
				return Optional.empty();
			}
			return this.resultMetadata.stream()
				.filter((metadata) -> "ResultCount".equals(metadata.metadataType()) && metadata.metadataItems() != null)
				.flatMap((metadata) -> metadata.metadataItems().stream())
				.filter((item) -> "TotalCount".equals(item.name()))
				.map(MetadataItem::count)
				.findFirst();
		}

	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record Metadata(String metadataType, List<MetadataItem> metadataItems) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record MetadataItem(String name, long count) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record Extension(Publisher publisher, String extensionName, String displayName, List<Version> versions,
			List<Statistic> statistics, List<String> categories, List<String> tags, Instant lastUpdated) {

		Double statistic(String name) {
			if (this.statistics == null) {
				return null;
			}
			return this.statistics.stream()
				.filter(statistic -> statistic.statisticName().equals(name))
				.map(Statistic::value)
				.findFirst()
				.orElse(null);
		}

		long statisticOrZero(String name) {
			Double value = statistic(name);
			return (value != null) ? Math.round(value) : 0;
		}

		String latestVersion() {
			return (this.versions == null || this.versions.isEmpty()) ? null : this.versions.getFirst().version();
		}

	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record Publisher(String publisherName, String displayName) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record Reviews(List<Review> reviews) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record Review(long id, String userDisplayName, Instant updatedDate, int rating, String text, String productVersion,
			boolean isDeleted, boolean isIgnored, Reply reply) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record Reply(String replyText, boolean isDeleted) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record Version(String version) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record Statistic(String statisticName, double value) {
	}

}
