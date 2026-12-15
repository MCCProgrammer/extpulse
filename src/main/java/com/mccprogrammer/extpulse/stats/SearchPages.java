package com.mccprogrammer.extpulse.stats;

import java.util.List;

import com.mccprogrammer.extpulse.auth.SignedInUser;
import com.mccprogrammer.extpulse.catalog.SearchTerms;
import com.mccprogrammer.extpulse.store.Store;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** The Search page: a store's search right now, with your extensions marked. */
@Controller
class SearchPages {

	private static final List<Store> STORES = List.of(Store.values()).stream().filter(SearchTerms::searchable).toList();

	private final StoreSearch search;

	SearchPages(StoreSearch search) {
		this.search = search;
	}

	@GetMapping("/app/search")
	String search(@AuthenticationPrincipal SignedInUser user,
			@RequestParam(defaultValue = "VS_MARKETPLACE") Store store, @RequestParam(defaultValue = "") String q,
			Model model) {
		model.addAttribute("stores", STORES);
		model.addAttribute("store", store);
		model.addAttribute("q", q);
		if (!q.isBlank()) {
			try {
				model.addAttribute("search", this.search.search(user.id(), store, q));
			}
			catch (ErrorResponseException ex) {
				model.addAttribute("error", ex.getBody().getDetail());
			}
		}
		return "stats/search";
	}

}
