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

import com.condation.cms.api.utils.PathUtil;
import java.util.Map;
import java.util.Objects;

record KeywordMapping(String url, Map<String, String> attributes, KeywordManager.Source source, int priority) {
	static String destination(String href) {
		int fragment = href.indexOf('#');
		String path = fragment < 0 ? href : href.substring(0, fragment);
		return path.startsWith("/") && !path.startsWith("//") ? PathUtil.normalizeURL(path) : path;
	}

	KeywordMapping {
		Objects.requireNonNull(url, "Missing autolink URL");
		if (url.isBlank()) {
			throw new IllegalArgumentException("Empty autolink URL");
		}
		attributes = Map.copyOf(attributes);
	}
}
