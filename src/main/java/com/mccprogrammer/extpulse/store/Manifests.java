package com.mccprogrammer.extpulse.store;

import java.net.URI;
import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;

/**
 * Reads an extension's package.json. Both VS Code stores answer the first request with a
 * redirect to where they keep the files, so one redirect is followed: only to the store's
 * own host or, over HTTPS, to a host of the store's file domains, never to a host a
 * response could name freely.
 */
final class Manifests {

	private Manifests() {
	}

	/**
	 * @param fileDomains domains the store keeps files under: the host itself or any host
	 * under it ({@code gallery.vsassets.io} allows {@code yzhang.gallery.vsassets.io})
	 */
	static String read(RestClient http, Store store, URI base, URI url, List<String> fileDomains) {
		URI current = url;
		for (int hop = 0; hop < 2; hop++) {
			if (!allowed(current, base, fileDomains)) {
				throw new StoreException(store, "package.json is on an unexpected host: " + current.getHost());
			}
			ResponseEntity<String> response = http.get().uri(current).retrieve().toEntity(String.class);
			URI location = response.getHeaders().getLocation();
			if (response.getStatusCode().is3xxRedirection() && location != null) {
				current = current.resolve(location);
				continue;
			}
			if (!response.getStatusCode().is2xxSuccessful() || response.getBody() == null
					|| response.getBody().isBlank()) {
				throw new StoreException(store, "package.json answered " + response.getStatusCode() + " without it");
			}
			return response.getBody();
		}
		throw new StoreException(store, "package.json redirected more than once");
	}

	static boolean allowed(URI url, URI base, List<String> fileDomains) {
		String host = url.getHost();
		if (host == null) {
			return false;
		}
		if (host.equals(base.getHost()) && url.getPort() == base.getPort()) {
			return true;
		}
		return "https".equals(url.getScheme())
				&& fileDomains.stream().anyMatch((domain) -> host.equals(domain) || host.endsWith("." + domain));
	}

}
