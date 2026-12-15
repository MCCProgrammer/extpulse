package com.mccprogrammer.extpulse.catalog;

import com.mccprogrammer.extpulse.auth.SignedInUser;
import com.mccprogrammer.extpulse.catalog.CompetitorController.NewCompetitor;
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
 * The forms on an extension's page that follow and drop competitors. They go back to the
 * page's Competitors section with what happened.
 */
@Controller
class CompetitorPages {

	private final Competitors competitors;

	CompetitorPages(Competitors competitors) {
		this.competitors = competitors;
	}

	@PostMapping("/app/extensions/{id}/competitors")
	String addFromPage(@AuthenticationPrincipal SignedInUser user, @PathVariable long id,
			@Valid @ModelAttribute NewCompetitor form, BindingResult result, RedirectAttributes redirect) {
		if (result.hasErrors()) {
			redirect.addFlashAttribute("error", "Choose a store and paste the competitor's ID or page address.");
		}
		else {
			try {
				Competitor added = this.competitors.add(user.id(), id, form.store(), form.idOrAddress());
				redirect.addFlashAttribute("notice",
						"Following " + added.displayName() + " on " + added.store().displayName() + ".");
			}
			catch (ErrorResponseException ex) {
				redirect.addFlashAttribute("error", ex.getBody().getDetail());
			}
		}
		return "redirect:/app/extensions/" + id + "#competitors";
	}

	@PostMapping("/app/extensions/{id}/competitors/{competitorId}/remove")
	String removeFromPage(@AuthenticationPrincipal SignedInUser user, @PathVariable long id,
			@PathVariable long competitorId, RedirectAttributes redirect) {
		try {
			this.competitors.remove(user.id(), competitorId);
			redirect.addFlashAttribute("notice", "Competitor removed.");
		}
		catch (ErrorResponseException ex) {
			redirect.addFlashAttribute("error", ex.getBody().getDetail());
		}
		return "redirect:/app/extensions/" + id + "#competitors";
	}

}
