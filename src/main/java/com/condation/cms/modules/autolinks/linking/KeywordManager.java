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

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.TreeMap;
import lombok.extern.slf4j.Slf4j;

/** Immutable keyword index. Each document uses one generation throughout. */
@Slf4j
public final class KeywordManager {
	// Declaration order breaks priority ties.
	enum Source { YAML, ARTICLE, TAXONOMY, VALUE }

	private static final Comparator<KeywordMapping> ORDER = Comparator
			.comparingInt(KeywordMapping::priority).reversed()
			.thenComparing(KeywordMapping::source)
			.thenComparing(KeywordMapping::url);

	private final Map<String, List<KeywordMapping>> conflicts;
	private final ProcessingConfig config;
	private final Map<String, KeywordMapping> mappings;
	private static final Pattern WORD_BOUNDARY = Pattern.compile("\\b", Pattern.UNICODE_CHARACTER_CLASS);
	private final Prefix root = new Prefix();

	// Constructed before publication. No mutable nodes escape this index.
	private static final class Prefix {
		final Map<Integer, Prefix> children = new HashMap<>();
		KeywordMapping target;
	}

	private KeywordManager(ProcessingConfig config, Map<String, KeywordMapping> mappings,
			Map<String, List<KeywordMapping>> conflicts) {
		this.conflicts = Map.copyOf(conflicts);
		this.config = config;
		this.mappings = Map.copyOf(mappings);
		this.mappings.forEach((keyword, mapping) -> {
			var prefix = root;
			for (int pos = 0; pos < keyword.length();) {
				int cp = keyword.codePointAt(pos);
				prefix = prefix.children.computeIfAbsent(cp, ignored -> new Prefix());
				pos += Character.charCount(cp);
			}
			prefix.target = mapping;
		});
	}

	private static int fold(int cp) {
		return Character.toLowerCase(Character.toUpperCase(cp));
	}

	private static String key(ProcessingConfig config, String keyword) {
		if (config.caseSensitive()) {
			return keyword;
		}
		var result = new StringBuilder(keyword.length());
		keyword.codePoints().forEach(cp -> result.appendCodePoint(fold(cp)));
		return result.toString();
	}

	ProcessingConfig config() {
		return config;
	}

	boolean isEmpty() {
		return mappings.isEmpty();
	}

	Map<String, List<String>> conflicts() {
		return conflicts.entrySet().stream().collect(Collectors.toUnmodifiableMap(Map.Entry::getKey,
				entry -> entry.getValue().stream().map(KeywordMapping::url).distinct().toList()));
	}

	record Match(int start, int end, KeywordMapping mapping) {}

	Collection<Match> matches(String text, String currentUrl) {
		var boundaries = new BitSet();
		if (config.wholeWordsOnly()) {
			var matcher = WORD_BOUNDARY.matcher(text);
			while (matcher.find()) {
				boundaries.set(matcher.start());
			}
		}

		var candidates = new ArrayList<Match>();
		for (int start = 0; start < text.length(); start += Character.charCount(text.codePointAt(start))) {
			if (config.wholeWordsOnly() && !boundaries.get(start)) {
				continue;
			}
			var prefix = root;
			for (int end = start; end < text.length() && !prefix.children.isEmpty();) {
				int cp = text.codePointAt(end);
				prefix = prefix.children.get(config.caseSensitive() ? cp : fold(cp));
				if (prefix == null) {
					break;
				}
				end += Character.charCount(cp);
				if (prefix.target != null && (!config.wholeWordsOnly() || boundaries.get(end))
						&& !KeywordMapping.destination(prefix.target.url()).equals(currentUrl)) {
					candidates.add(new Match(start, end, prefix.target));
				}
			}
		}

		// Stable sorting gives the earlier occurrence precedence for equal lengths.
		candidates.sort(Comparator.comparingInt((Match m) -> m.end() - m.start()).reversed());
		var selected = new TreeMap<Integer, Match>();
		for (var match : candidates) {
			var previous = selected.lowerEntry(match.end());
			if (previous == null || previous.getValue().end() <= match.start()) {
				selected.put(match.start(), match);
			}
		}
		return selected.values();
	}

	public static final class Builder {
		private final ProcessingConfig config;
		private final Map<String, KeywordMapping> mappings = new HashMap<>();
		private final Map<String, Set<KeywordMapping>> duplicates = new HashMap<>();

		public Builder(ProcessingConfig config) {
			this.config = config;
		}

		public void add(String url, Map<String, String> attributes, List<String> keywords) {
			add(url, attributes, keywords, Source.YAML, 100);
		}

		void add(String url, Map<String, String> attributes, List<String> keywords, Source source, int priority) {
			var mapping = new KeywordMapping(url, attributes, source, priority);
			for (String keyword : keywords) {
				if (keyword != null && keyword.length() >= 2 && !keyword.isBlank()) {
					String normalized = key(config, keyword);
					var old = mappings.putIfAbsent(normalized, mapping);
					if (old == null) {
						continue;
					}
					if (!old.url().equals(url)) {
						var candidates = duplicates.computeIfAbsent(normalized, ignored -> new HashSet<>());
						candidates.add(old);
						candidates.add(mapping);
					}
					if (ORDER.compare(mapping, old) < 0) {
						mappings.put(normalized, mapping);
					}
				}
			}
		}

		public KeywordManager build() {
			return build(null);
		}

		KeywordManager build(KeywordManager previous) {
			var conflicts = new TreeMap<String, List<KeywordMapping>>();
			duplicates.forEach((keyword, candidates) -> {
				candidates.add(mappings.get(keyword));
				conflicts.put(keyword, candidates.stream().sorted(ORDER).toList());
			});
			if (previous != null && previous.config.equals(config) && previous.mappings.equals(mappings)
					&& previous.conflicts.equals(conflicts)) {
				return previous;
			}
			var result = new KeywordManager(config, mappings, conflicts);
			conflicts.forEach((keyword, candidates) -> {
				if (previous == null || !candidates.equals(previous.conflicts.get(keyword))) {
					var targets = candidates.stream()
							.map(m -> m.url() + " (" + m.source() + ", " + m.priority() + ")")
							.collect(Collectors.joining(", "));
					log.warn("Duplicate autolink '{}': {} -> {}", keyword, targets, mappings.get(keyword).url());
				}
			});
			return result;
		}
	}
}
