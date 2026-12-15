package com.mccprogrammer.extpulse.catalog;

import com.mccprogrammer.extpulse.auth.AuthenticatedAccount;
import com.mccprogrammer.extpulse.store.Store;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Following and dropping search terms. Where the extension comes up for them is in the
 * stats; {@link SearchTermPages} does the same as forms.
 */
@RestController
class SearchTermController {

	private final SearchTerms terms;

	SearchTermController(SearchTerms terms) {
		this.terms = terms;
	}

	/**
	 * Follows where your extension comes up when someone searches a store (VS_MARKETPLACE
	 * or OPEN_VSX) for the term. It is searched now and then every day.
	 */
	@PostMapping("/api/extensions/{id}/search-terms")
	@ResponseStatus(HttpStatus.CREATED)
	SearchTerm add(@AuthenticationPrincipal Jwt token, @PathVariable long id, @Valid @RequestBody NewSearchTerm term) {
		return this.terms.add(AuthenticatedAccount.id(token), id, term.store(), term.term());
	}

	@DeleteMapping("/api/search-terms/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void remove(@AuthenticationPrincipal Jwt token, @PathVariable long id) {
		this.terms.remove(AuthenticatedAccount.id(token), id);
	}

	record NewSearchTerm(@NotNull Store store, @NotBlank @Size(max = SearchTerms.MAX_LENGTH) String term) {
	}

}
