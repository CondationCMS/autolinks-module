package com.condation.cms.modules.autolinks.linking;

/*-
 * #%L
 * autolinks-module
 * %%
 * Copyright (C) 2024 - 2025 CondationCMS
 * %%
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 * 
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 * 
 * You should have received a copy of the GNU General Public
 * License along with this program.  If not, see
 * <http://www.gnu.org/licenses/gpl-3.0.html>.
 * #L%
 */

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.Builder;
import org.jsoup.select.Selector;

@Builder(toBuilder = true, builderMethodName = "")
public record ProcessingConfig(boolean caseSensitive, boolean wholeWordsOnly,
		int linkFrequency, int totalLinkCount, boolean useTaxonomies,
		boolean useTaxonomyValues, Set<String> excludedTags, List<String> excludeSelectors,
		boolean countExistingLinks) {

	public static final ProcessingConfig DEFAULT = new ProcessingConfig(false, true, 2, 10,
			true, false, Set.of("a", "script", "style", "code", "pre"), List.of(), false);

	public ProcessingConfig {
		if (linkFrequency < 0 || totalLinkCount < 0) {
			throw new IllegalArgumentException("Link limits must be non-negative");
		}
		excludeSelectors = List.copyOf(excludeSelectors);
		excludeSelectors.forEach(Selector::evaluatorOf);
		excludedTags = excludedTags.stream().map(tag -> tag.toLowerCase(Locale.ROOT))
				.collect(Collectors.toUnmodifiableSet());
	}

	public boolean isExcludedTag(String tag) {
		return "a".equals(tag) || excludedTags.contains(tag);
	}
}
