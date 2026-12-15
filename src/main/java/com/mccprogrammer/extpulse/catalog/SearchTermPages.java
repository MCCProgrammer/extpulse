package com.mccprogrammer.extpulse.catalog;

import com.mccprogrammer.extpulse.auth.SignedInUser;
import com.mccprogrammer.extpulse.catalog.SearchTermController.NewSearchTerm;
import jakarta.validation.Valid;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.validation.BindingResult;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * The forms on an extension's page that follow and drop search terms. They go back to the
 * page's Search section with what happened.
 */
@Controller
class SearchTermPages {

	private final SearchTerms terms;

	SearchTermPages(SearchTerms terms) {
		this.terms = terms;
	}

	@PostMapping("/app/extensions/{id}/search-terms")
	String addFromPage(@AuthenticationPrincipal SignedInUser user, @PathVariable long id,
			@Valid @ModelAttribute NewSearchTerm form, BindingResult result, RedirectAttributes redirect) {
		if (result.hasErrors()) {
			redirect.addFlashAttribute("error",
					"Choose a store and type a search term of up to " + SearchTerms.MAX_LENGTH + " characters.");
		}
		else {
			try {
				SearchTerm added = this.terms.add(user.id(), id, form.store(), form.term());
				redirect.addFlashAttribute("notice",
						"Following \"" + added.term() + "\" on " + added.store().displayName() + ".");
			}
			catch (ErrorResponseException ex) {
				redirect.addFlashAttribute("error", ex.getBody().getDetail());
			}
		}
		return "redirect:/app/extensions/" + id + "#search";
	}

	@PostMapping("/app/extensions/{id}/search-terms/{termId}/remove")
	String removeFromPage(@AuthenticationPrincipal SignedInUser user, @PathVariable long id, @PathVariable long termId,
			RedirectAttributes redirect) {
		try {
			this.terms.remove(user.id(), termId);
			redirect.addFlashAttribute("notice", "Search term removed.");
		}
		catch (ErrorResponseException ex) {
			redirect.addFlashAttribute("error", ex.getBody().getDetail());
		}
		return "redirect:/app/extensions/" + id + "#search";
	}

}
