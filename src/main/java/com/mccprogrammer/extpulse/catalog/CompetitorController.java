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
 * Following and dropping competitors. Where an extension stands among them is in the
 * stats; {@link CompetitorPages} does the same as forms.
 */
@RestController
class CompetitorController {

	private final Competitors competitors;

	CompetitorController(Competitors competitors) {
		this.competitors = competitors;
	}

	/**
	 * Follows another publisher's listing as a competitor of your extension. idOrAddress
	 * is its ID on the store or the address of its page; its numbers start today.
	 */
	@PostMapping("/api/extensions/{id}/competitors")
	@ResponseStatus(HttpStatus.CREATED)
	Competitor add(@AuthenticationPrincipal Jwt token, @PathVariable long id,
			@Valid @RequestBody NewCompetitor competitor) {
		return this.competitors.add(AuthenticatedAccount.id(token), id, competitor.store(), competitor.idOrAddress());
	}

	@DeleteMapping("/api/competitors/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void remove(@AuthenticationPrincipal Jwt token, @PathVariable long id) {
		this.competitors.remove(AuthenticatedAccount.id(token), id);
	}

	record NewCompetitor(@NotNull Store store, @NotBlank @Size(max = 500) String idOrAddress) {
	}

}
