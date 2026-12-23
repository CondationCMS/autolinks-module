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

import com.condation.cms.api.feature.Feature;
import com.condation.cms.api.feature.features.CurrentNodeFeature;
import com.condation.cms.api.request.RequestContext;
import com.condation.cms.api.utils.HTTPUtil;
import com.condation.cms.api.utils.PathUtil;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.TextNode;

public class KeywordLinkProcessor implements Feature {
	private volatile KeywordManager index;
	private String lastYaml;

	public KeywordLinkProcessor() {
		this(new KeywordManager.Builder(ProcessingConfig.DEFAULT).build());
	}

	public KeywordLinkProcessor(KeywordManager index) {
		this.index = index;
	}

	/** Conflicting keywords and their candidate URLs, winning URL first. */
	public Map<String, List<String>> conflicts() {
		return index.conflicts();
	}

	public void update(KeywordConfiguration configuration) throws IOException {
		refresh(configuration, true);
	}

	public synchronized boolean refresh(KeywordConfiguration configuration, boolean contentChanged) throws IOException {
		String yaml = configuration.readYaml();
		if (!contentChanged && yaml.equals(lastYaml)) {
			return false;
		}
		var next = configuration.load(yaml, index);
		lastYaml = yaml;
		if (next == index) {
			return false;
		}
		index = next;
		return true;
	}

	public String process(String html, RequestContext request) {
		var snapshot = index;
		if (html == null || html.length() < 2 || snapshot.isEmpty()) {
			return html;
		}
		var node = request.get(CurrentNodeFeature.class).node();
		var document = Jsoup.parseBodyFragment(html);
		document.outputSettings().prettyPrint(false);
		var renderer = new Renderer(snapshot, request, PathUtil.toURL(node.uri()));
		renderer.prepare(document.body());
		int existing = renderer.total;
		renderer.visit(document.body());
		return renderer.total == existing ? html : document.body().html();
	}

	private static final class Renderer {
		private final KeywordManager index;
		private final RequestContext request;
		private final String currentUrl;
		private final Map<String, Integer> counts = new HashMap<>();
		private final Set<Element> excluded = new HashSet<>();
		private int total;

		Renderer(KeywordManager index, RequestContext request, String currentUrl) {
			this.index = index;
			this.request = request;
			this.currentUrl = currentUrl;
		}

		void prepare(Element body) {
			for (String selector : index.config().excludeSelectors()) {
				excluded.addAll(body.select(selector));
			}
			if (index.config().countExistingLinks()) {
				for (var anchor : body.select("a[href]")) {
					String href = anchor.attr("href").trim();
					if (!href.isEmpty() && !href.startsWith("#")) {
						counts.merge(KeywordMapping.destination(href), 1, Integer::sum);
						total++;
					}
				}
			}
		}

		void visit(Element element) {
			if (excluded.contains(element) || index.config().isExcludedTag(element.normalName())
					|| element.hasAttr("data-no-autolinks")) {
				return;
			}
			for (var child : List.copyOf(element.childNodes())) {
				if (total >= index.config().totalLinkCount()) {
					break;
				}
				if (child instanceof TextNode text) {
					link(text);
				} else if (child instanceof Element nested) {
					visit(nested);
				}
			}
		}

		private void link(TextNode node) {
			String text = node.getWholeText();
			int offset = 0;
			for (var match : index.matches(text, currentUrl)) {
				if (total >= index.config().totalLinkCount()) {
					break;
				}
				var mapping = match.mapping();
				var href = HTTPUtil.modifyUrl(mapping.url(), request);
				var url = KeywordMapping.destination(href);
				if (counts.getOrDefault(url, 0) >= index.config().linkFrequency()) {
					continue;
				}
				if (offset < match.start()) {
					node.before(new TextNode(text.substring(offset, match.start())));
				}
				var anchor = new Element("a").attr("href", href);
				mapping.attributes().forEach(anchor::attr);
				anchor.text(text.substring(match.start(), match.end()));
				node.before(anchor);
				offset = match.end();
				counts.merge(url, 1, Integer::sum);
				total++;
			}
			if (offset == text.length() && offset > 0) {
				node.remove();
			} else if (offset > 0) {
				node.text(text.substring(offset));
			}
		}
	}
}
