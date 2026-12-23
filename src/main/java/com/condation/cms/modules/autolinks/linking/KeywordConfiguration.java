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

import com.condation.cms.api.db.DB;
import com.condation.cms.api.repository.ContentRepository;
import com.condation.cms.api.utils.MapUtil;
import com.condation.cms.api.utils.PathUtil;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.yaml.snakeyaml.Yaml;

public record KeywordConfiguration(Path configFile, ContentRepository repository, DB db) {

	KeywordManager load() throws IOException {
		return load(readYaml(), null);
	}

	String readYaml() throws IOException {
		return Files.notExists(configFile) ? "" : Files.readString(configFile);
	}

	@SuppressWarnings("unchecked")
	KeywordManager load(String source, KeywordManager previous) {
		Map<String, Object> yaml = new Yaml().load(source);
		if (yaml == null) {
			yaml = Map.of();
		}
		var defaults = ProcessingConfig.DEFAULT;
		var tags = new HashSet<String>(yaml.containsKey("excludeTags")
				? (List<String>) yaml.get("excludeTags") : defaults.excludedTags());
		tags.addAll((List<String>) yaml.getOrDefault("additionalExcludeTags", List.of()));
		var config = new ProcessingConfig(
				(boolean) yaml.getOrDefault("caseSensitive", defaults.caseSensitive()),
				(boolean) yaml.getOrDefault("wholeWordsOnly", defaults.wholeWordsOnly()),
				(int) yaml.getOrDefault("linkFrequency", defaults.linkFrequency()),
				(int) yaml.getOrDefault("totalLinkCount", defaults.totalLinkCount()),
				(boolean) yaml.getOrDefault("useTaxonomies", defaults.useTaxonomies()),
				(boolean) yaml.getOrDefault("useTaxonomyValues", defaults.useTaxonomyValues()),
				tags, (List<String>) yaml.getOrDefault("excludeSelectors", List.of()),
				(boolean) yaml.getOrDefault("countExistingLinks", defaults.countExistingLinks()));

		var index = new KeywordManager.Builder(config);
		for (var node : repository.query().whereExists("autolinks.keywords").get()) {
			if (!node.getMetaValue("autolinks.targetEnabled", true)) {
				continue;
			}
			var keywords = (List<String>) MapUtil.getValue(node.data(), "autolinks.keywords");
			index.add(PathUtil.toURL(node.uri()), Map.of(), keywords, KeywordManager.Source.ARTICLE,
					node.getMetaValue("autolinks.priority", 50));
		}
		if (config.useTaxonomies() || config.useTaxonomyValues()) {
			db.getTaxonomies().all().forEach(taxonomy -> {
				String base = "/" + taxonomy.slug;
				if (config.useTaxonomies()) {
					index.add(base, Map.of(), List.of(taxonomy.title), KeywordManager.Source.TAXONOMY, 20);
				}
				if (config.useTaxonomyValues()) {
					taxonomy.getValues().values().forEach(value ->
							index.add(base + "/" + value.id, Map.of(), List.of(value.title),
									KeywordManager.Source.VALUE, 10));
				}
			});
		}
		var replacements = (List<Map<String, Object>>) yaml.getOrDefault("replacements", List.of());
		for (var replacement : replacements) {
			index.add((String) replacement.get("link"), Map.of(), (List<String>) replacement.get("keywords"),
					KeywordManager.Source.YAML, (int) replacement.getOrDefault("priority", 100));
		}
		return index.build(previous);
	}
}
