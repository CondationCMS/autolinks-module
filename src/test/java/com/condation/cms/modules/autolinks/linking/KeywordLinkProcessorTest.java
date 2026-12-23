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
import com.condation.cms.api.annotations.Scope;
import com.condation.cms.api.db.ContentNode;
import com.condation.cms.api.db.DB;
import com.condation.cms.api.eventbus.EventBus;
import com.condation.cms.api.eventbus.EventListener;
import com.condation.cms.api.eventbus.events.ContentChangedEvent;
import com.condation.cms.api.eventbus.events.InvalidateContentCacheEvent;
import com.condation.cms.api.feature.features.CronJobSchedulerFeature;
import com.condation.cms.api.feature.features.CurrentNodeFeature;
import com.condation.cms.api.feature.features.DBFeature;
import com.condation.cms.api.feature.features.EventBusFeature;
import com.condation.cms.api.feature.features.RepositoryFeature;
import com.condation.cms.api.feature.features.SitePropertiesFeature;
import com.condation.cms.api.hooks.Hooks;
import com.condation.cms.api.module.SiteModuleContext;
import com.condation.cms.api.repository.ContentRepository;
import com.condation.cms.api.request.RequestContext;
import com.condation.cms.api.request.RequestContextScope;
import com.condation.cms.api.scheduler.CronJob;
import com.condation.cms.api.scheduler.CronJobScheduler;
import com.condation.cms.api.SiteProperties;
import com.condation.cms.hooksystem.CMSHookSystem;
import com.condation.cms.modules.autolinks.extensions.ContentFilterExtension;
import com.condation.cms.modules.autolinks.extensions.LifeCycleExtension;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.*;

import java.util.ArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.mockito.Mockito;

class KeywordLinkProcessorTest {

	private KeywordLinkProcessor processor;
	private ProcessingConfig defaultConfig;

	@BeforeEach
	void setUp() {
		defaultConfig = ProcessingConfig.DEFAULT.toBuilder()
				.caseSensitive(false)
				.wholeWordsOnly(true)
				.linkFrequency(10)
				.totalLinkCount(100)
				.build();
		processor = javaProcessor(defaultConfig);
	}

	@Test
	void rendersEscapedTextWithoutReinterpretingIt() {
		assertThat(processor.process("Java &lt;b&gt;Text&lt;/b&gt;", createRequestContext()))
				.isEqualTo("<a href=\"https://test.com\">Java</a> &lt;b&gt;Text&lt;/b&gt;");
	}

	@Test
	void usesUnicodeCaseAndWordBoundaries() {
		updateKeywords(List.of(new KW("/fruit", "Äpfel", "Öl", "rot")));
		assertThat(processor.process("ÄPFEL Öl rotä", createRequestContext()))
				.isEqualTo("<a href=\"/fruit\">ÄPFEL</a> <a href=\"/fruit\">Öl</a> rotä");
	}

	@Test
	void linksInDocumentOrderAndRespectsLimitsAcrossIdenticalNodes() {
		defaultConfig = defaultConfig.toBuilder().linkFrequency(1).build();
		updateKeywords(List.of(new KW("/java", "Java")));
		String input = "<p><em>Java</em> Java</p><p>Java</p>";
		assertThat(processor.process(input, createRequestContext()))
				.isEqualTo("<p><em><a href=\"/java\">Java</a></em> Java</p><p>Java</p>");
		assertThat(processor.process(input, createRequestContext("java/index.md"))).isEqualTo(input);
	}

	@Test
	void skipsSelfLinksWithTrailingSlashAndFragment() {
		updateKeywords(List.of(new KW("/java/#intro", "Java")));
		assertThat(processor.process("Java", createRequestContext("java/index.md"))).isEqualTo("Java");
	}

	@Test
	void onlyAcceptedMatchesConsumeTheBudget() {
		defaultConfig = defaultConfig.toBuilder().linkFrequency(1).totalLinkCount(2).build();
		updateKeywords(List.of(new KW("/long", "Nachhaltige Weihnachten"),
				new KW("/short", "Weihnachten"), new KW("/third", "Neujahr")));
		assertThat(processor.process("Nachhaltige Weihnachten Weihnachten Neujahr", createRequestContext()))
				.isEqualTo("<a href=\"/long\">Nachhaltige Weihnachten</a> <a href=\"/short\">Weihnachten</a> Neujahr");
	}

	@Test
	void appliesSettingsBeforeIndexingFrontmatterAndRendersPerRequest(@TempDir Path dir) throws Exception {
		Path file = dir.resolve("autolinks.yaml");
		Files.writeString(file, "caseSensitive: true\nuseTaxonomies: false\n");
		var repository = Mockito.mock(ContentRepository.class, Mockito.RETURNS_DEEP_STUBS);
		var target = new ContentNode("java/index.md", "/java", "Java",
				Map.of("autolinks", Map.of("keywords", List.of("Java"))));
		Mockito.when(repository.query().whereExists("autolinks.keywords").get()).thenReturn(List.of(target));
		var db = Mockito.mock(DB.class, Mockito.RETURNS_DEEP_STUBS);
		Mockito.when(db.getTaxonomies().all()).thenReturn(List.of());
		var source = new KeywordConfiguration(file, repository, db);
		processor.update(source);
		var request = createRequestContext();
		Mockito.when(request.get(SitePropertiesFeature.class).siteProperties().contextPath()).thenReturn("/blog");
		assertThat(processor.process("Java java", request)).isEqualTo("<a href=\"/blog/java\">Java</a> java");
		assertThat(processor.process("Java java", createRequestContext())).isEqualTo("<a href=\"/java\">Java</a> java");
		Files.delete(file);
		processor.update(source);
		assertThat(processor.process("java", createRequestContext())).isEqualTo("<a href=\"/java\">java</a>");
	}

	@Test
	void prioritizesTargetsIndependentlyOfLoadOrder() {
		for (var urls : List.of(List.of("/z", "/a"), List.of("/a", "/z"))) {
			var builder = new KeywordManager.Builder(defaultConfig);
			for (var url : urls) {
				builder.add(url, Map.of(), List.of("Java"), KeywordManager.Source.ARTICLE, 50);
			}
			assertThat(new KeywordLinkProcessor(builder.build()).process("Java", createRequestContext()))
					.contains("href=\"/a\"");
			builder.add("/yaml", Map.of(), List.of("java"), KeywordManager.Source.YAML, 50);
			assertThat(new KeywordLinkProcessor(builder.build()).process("Java", createRequestContext()))
					.contains("href=\"/yaml\"");
		}
	}

	@Test
	void respectsArticleOverridesAndExclusions(@TempDir Path dir) throws Exception {
		var file = dir.resolve("autolinks.yaml");
		Files.writeString(file, """
				useTaxonomies: false
				additionalExcludeTags: [H2]
				excludeSelectors: ['aside .promo']
				replacements:
				  - link: /central
				    priority: 60
				    keywords: [Java, JVM]
				""");
		var repository = Mockito.mock(ContentRepository.class, Mockito.RETURNS_DEEP_STUBS);
		var article = new ContentNode("article.md", "/article", "Java", Map.of("autolinks",
				Map.of("disabled", true, "priority", 70, "keywords", List.of("Java"))));
		var hidden = new ContentNode("hidden.md", "/hidden", "JVM", Map.of("autolinks",
				Map.of("targetEnabled", false, "priority", 200, "keywords", List.of("JVM"))));
		Mockito.when(repository.query().whereExists("autolinks.keywords").get()).thenReturn(List.of(article, hidden));
		var source = new KeywordConfiguration(file, repository, Mockito.mock(DB.class));
		processor.update(source);
		String excluded = "<h2>Java</h2><code>Java</code><aside><div class=\"promo\"><em>Java</em></div></aside>";
		assertThat(processor.process(excluded + "Java JVM", createRequestContext()))
				.isEqualTo(excluded + "<a href=\"/article\">Java</a> <a href=\"/central\">JVM</a>");
		Files.writeString(file, "excludeSelectors: ['.broken[']");
		assertThatThrownBy(() -> processor.update(source))
				.isInstanceOf(org.jsoup.select.Selector.SelectorParseException.class);
		assertThat(processor.process("Java", createRequestContext())).contains("/article");
	}

	@Test
	void loadsTaxonomyAndValueTargetsWithLowerDefaultPriorities(@TempDir Path dir) throws Exception {
		var file = dir.resolve("autolinks.yaml");
		Files.writeString(file, "useTaxonomyValues: true");
		var taxonomy = new com.condation.cms.api.db.taxonomy.Taxonomy("Farben", "farben", "color");
		taxonomy.values.put("blau", new com.condation.cms.api.db.taxonomy.Value("blau", "Blau"));
		taxonomy.values.put("rot", new com.condation.cms.api.db.taxonomy.Value("rot", "Rot"));
		var db = Mockito.mock(DB.class, Mockito.RETURNS_DEEP_STUBS);
		Mockito.when(db.getTaxonomies().all()).thenReturn(List.of(taxonomy));
		var repository = Mockito.mock(ContentRepository.class, Mockito.RETURNS_DEEP_STUBS);
		var article = new ContentNode("artikel.md", "/artikel", "Rot",
				Map.of("autolinks", Map.of("keywords", List.of("Rot"))));
		Mockito.when(repository.query().whereExists("autolinks.keywords").get()).thenReturn(List.of(article));
		processor.update(new KeywordConfiguration(file, repository, db));
		assertThat(processor.process("Farben Blau Rot", createRequestContext()))
				.isEqualTo("<a href=\"/farben\">Farben</a> <a href=\"/farben/blau\">Blau</a> <a href=\"/artikel\">Rot</a>");
		assertThat(processor.conflicts().get("rot")).containsExactly("/artikel", "/farben/rot");
	}

	@Test
	void countsManualLinksBeforeRenderingEvenWhenTheyAppearLater() {
		defaultConfig = defaultConfig.toBuilder().linkFrequency(1).totalLinkCount(2).countExistingLinks(true).build();
		updateKeywords(List.of(new KW("/java", "Java"), new KW("/cms", "CMS"), new KW("/test", "Test")));
		String manual = "<a href=\"/java/#part\">manual</a>";
		assertThat(processor.process("Java CMS Test " + manual, createRequestContext()))
				.isEqualTo("Java <a href=\"/cms\">CMS</a> Test " + manual);
	}

	@Test
	void supportsLargeKeywordIndexesAndSharedPrefixes() {
		var builder = new KeywordManager.Builder(defaultConfig);
		for (int i = 0; i < 10_000; i++) {
			builder.add("/" + i, Map.of(), List.of("Thema" + i));
		}
		var index = builder.build();
		assertThat(builder.build(index)).isSameAs(index);
		assertThat(new KeywordLinkProcessor(index).process("Thema9999 Thema12345", createRequestContext()))
				.isEqualTo("<a href=\"/9999\">Thema9999</a> Thema12345");
	}

	@Test
	void registersRequestFilterAndLoadsConfigOnActivation(@TempDir Path dir) throws Exception {
		Path file = dir.resolve("autolinks.yaml");
		Files.writeString(file, """
				useTaxonomies: false
				caseSensitive: true
				replacements:
				  - link: /java
				    keywords: [Java]
				""");
		var db = Mockito.mock(DB.class, Mockito.RETURNS_DEEP_STUBS);
		Mockito.when(db.getFileSystem().resolve("config/autolinks.yaml")).thenReturn(file);
		var repository = Mockito.mock(ContentRepository.class, Mockito.RETURNS_DEEP_STUBS);
		Mockito.when(repository.query().whereExists("autolinks.keywords").get()).thenReturn(List.of());
		var scheduler = Mockito.mock(CronJobScheduler.class);
		var site = new SiteModuleContext();
		var events = Mockito.mock(EventBus.class);
		site.add(EventBusFeature.class, new EventBusFeature(events));
		site.add(DBFeature.class, new DBFeature(db));
		site.add(RepositoryFeature.class, new RepositoryFeature(repository, null));
		site.add(CronJobSchedulerFeature.class, new CronJobSchedulerFeature(scheduler));
		var lifecycle = new LifeCycleExtension();
		lifecycle.setContext(site);
		lifecycle.init();
		lifecycle.activate();
		Mockito.verify(db, Mockito.never()).getTaxonomies();

		var filter = new ContentFilterExtension();
		filter.setContext(site);
		var hooks = new CMSHookSystem(Scope.REQUEST);
		hooks.register(filter);
		String input = "Java java <code>Java</code> <span data-no-autolinks>Java</span>";
		var request = createRequestContext();
		assertThat(hooks.doFilter(Hooks.CONTENT_FILTER.hook(), input)).isEqualTo(input);
		ScopedValue.where(RequestContextScope.REQUEST_CONTEXT, request).run(() -> {
			assertThat(hooks.doFilter(Hooks.CONTENT_FILTER.hook(), input))
					.isEqualTo("<a href=\"/java\">Java</a> java <code>Java</code> <span data-no-autolinks>Java</span>");
			Mockito.when(request.get(CurrentNodeFeature.class).node().getMetaValue("autolinks.disabled", false))
					.thenReturn(true);
			assertThat(hooks.doFilter(Hooks.CONTENT_FILTER.hook(), input)).isEqualTo(input);
		});

		var active = site.get(KeywordLinkProcessor.class);
		var job = ArgumentCaptor.forClass(CronJob.class);
		Mockito.verify(scheduler).schedule(Mockito.anyString(), Mockito.eq("autolinks-module.refresh"), job.capture());
		Mockito.clearInvocations(repository);
		job.getValue().accept(null);
		Mockito.verify(repository, Mockito.never()).query();
		ArgumentCaptor<EventListener<ContentChangedEvent>> listener = ArgumentCaptor.captor();
		Mockito.verify(events).register(Mockito.eq(ContentChangedEvent.class), listener.capture());
		listener.getValue().consum(new ContentChangedEvent(dir));
		job.getValue().accept(null);
		Mockito.verify(repository).query();
		Mockito.verify(events, Mockito.never()).publish(Mockito.any(InvalidateContentCacheEvent.class));
		Files.writeString(file, Files.readString(file).replace("/java", "/new"));
		job.getValue().accept(null);
		Mockito.verify(events).publish(Mockito.any(InvalidateContentCacheEvent.class));
		var source = new KeywordConfiguration(file, repository, db);
		Files.writeString(file, "replacements: [");
		assertThatThrownBy(() -> active.update(source)).isInstanceOf(org.yaml.snakeyaml.error.YAMLException.class);
		assertThat(active.process("Java", createRequestContext())).isEqualTo("<a href=\"/new\">Java</a>");
		Mockito.when(db.getTaxonomies().all()).thenReturn(List.of());
		Files.writeString(file, "");
		active.update(source);
		assertThat(active.process("Java", createRequestContext())).isEqualTo("Java");
		Files.delete(file);
		assertThat(source.load().config()).isEqualTo(ProcessingConfig.DEFAULT);
		lifecycle.deactivate();
		Mockito.verify(scheduler).remove("autolinks-module.refresh");
	}

	private RequestContext createRequestContext() {
		return createRequestContext("/index.md");
	}

	private RequestContext createRequestContext(String uri) {
		var node = Mockito.mock(ContentNode.class);
		Mockito.when(node.uri()).thenReturn(uri);
		var properties = Mockito.mock(SiteProperties.class);
		Mockito.when(properties.contextPath()).thenReturn("/");
		var request = new RequestContext();
		request.add(SitePropertiesFeature.class, new SitePropertiesFeature(properties));
		request.add(CurrentNodeFeature.class, new CurrentNodeFeature(node));
		return request;
	}

	private void updateKeywords(List<KW> keywords) {
		var builder = new KeywordManager.Builder(defaultConfig);
		keywords.forEach(kw -> builder.add(kw.url, kw.attributes, List.of(kw.keywords)));
		processor = new KeywordLinkProcessor(builder.build());
	}

	private KeywordLinkProcessor javaProcessor(ProcessingConfig config) {
		var builder = new KeywordManager.Builder(config);
		builder.add("https://test.com", Map.of(), List.of("Java"));
		return new KeywordLinkProcessor(builder.build());
	}

	private static record KW(String url, Map<String, String> attributes, String... keywords) {

		public KW(String url, String... keywords) {
			this(url, Map.of(), keywords);
		}
	}

	;
	
	@Nested
	@DisplayName("Basic Functionality Tests")
	class BasicTests {

		@Test
		@DisplayName("Should replace single keyword with link")
		void shouldReplaceSingleKeyword() {

			updateKeywords(List.of(
					new KW("https://test.com", "Java")
			));

			String result = processor.process("<div>Learn Java programming</div>", createRequestContext());

			assertThat(result)
					.contains("<a href=\"https://test.com\">Java</a>")
					.startsWith("<div>")
					.endsWith("</div>")
					.containsSubsequence("Learn", "Java", "programming");
		}

		@Test
		@DisplayName("Should handle multiple keywords for same URL")
		void shouldHandleMultipleKeywords() {
			updateKeywords(List.of(
					new KW("https://test.com", "Java", "Python")
			));

			String result = processor.process("<div>Learn Java and Python programming</div>", createRequestContext());

			assertThat(result)
					.isEqualToIgnoringWhitespace(
							"<div>Learn <a href=\"https://test.com\">Java</a> and <a href=\"https://test.com\">Python</a> programming</div>");
		}

		@Test
		@DisplayName("Should add custom attributes to links")
		void shouldAddCustomAttributes() {
			Map<String, String> attributes = new HashMap<>();
			attributes.put("class", "external");
			attributes.put("target", "_blank");

			updateKeywords(List.of(
					new KW("https://test.com", attributes, "Java")
			));

			String result = processor.process("<div>Learn Java</div>", createRequestContext());

			assertThat(result)
					.contains("href=\"https://test.com\"")
					.contains("class=\"external\"")
					.contains("target=\"_blank\"");
		}
	}

	@Nested
	@DisplayName("Edge Cases and Input Validation")
	class EdgeCasesTests {

		@ParameterizedTest
		@NullAndEmptySource
		@ValueSource(strings = {" ", "\t", "\n"})
		@DisplayName("Should handle null and empty inputs")
		void shouldHandleNullAndEmptyInputs(String input) {
			String result = processor.process(input, createRequestContext());
			assertThat(result).isEqualTo(input);
		}

		@Test
		@DisplayName("Should not modify existing links")
		void shouldNotModifyExistingLinks() {
			updateKeywords(List.of(
					new KW("https://new.com", "Java")
			));

			String input = "<div><a href=\"https://old.com\">Java</a> and more Java</div>";
			String result = processor.process(input, createRequestContext());

			assertThat(result)
					.contains("<a href=\"https://old.com\">Java</a>")
					.contains("<a href=\"https://new.com\">Java</a>")
					.containsPattern("<a href=\"https://old\\.com\">Java</a>.*<a href=\"https://new\\.com\">Java</a>");
		}

		@Test
		@DisplayName("Should handle nested HTML elements")
		void shouldHandleNestedElements() {
			updateKeywords(List.of(
					new KW("https://test.com", "Java")
			));

			String input = "<div><span>Learn Java</span> and <b>Java basics</b></div>";
			String result = processor.process(input, createRequestContext());

			assertThat(result)
					.isEqualToIgnoringWhitespace("<div><span>Learn <a href=\"https://test.com\">Java</a></span> and <b><a href=\"https://test.com\">Java</a> basics</b></div>");
		}
	}

	@Nested
	@DisplayName("Configuration Tests")
	class ConfigurationTests {

		@Test
		@DisplayName("Should respect case sensitivity setting")
		void shouldRespectCaseSensitivity() {
			ProcessingConfig caseSensitiveConfig = ProcessingConfig.DEFAULT.toBuilder()
					.caseSensitive(true)
					.build();

			KeywordLinkProcessor sensitiveProcessor = javaProcessor(caseSensitiveConfig);

			String result = sensitiveProcessor.process("<div>Learn Java and java</div>", createRequestContext());

			assertThat(result)
					.isEqualToIgnoringWhitespace("<div>Learn <a href=\"https://test.com\">Java</a> and java</div>");
		}

		@Test
		@DisplayName("Should respect excluded tags")
		void shouldRespectExcludedTags() {
			updateKeywords(List.of(
					new KW("https://test.com", "Java")
			));

			String input = "<div>Learn Java <code>Java code</code> <pre>Java example</pre></div>";
			String result = processor.process(input, createRequestContext());

			assertThat(result)
					.contains("<a href=\"https://test.com\">Java</a>")
					.contains("<code>Java code</code>")
					.contains("<pre>Java example</pre>")
					.doesNotContain("<code><a")
					.doesNotContain("<pre><a");
		}
	}

	@Nested
	@DisplayName("Performance Tests")
	class PerformanceTests {

		@Test
		@DisplayName("Should handle concurrent processing")
		void shouldHandleConcurrentProcessing() throws Exception {
			int threadCount = 10;
			String input = "<div>Learn Java programming</div>";
			String expected = "<div>Learn <a href=\"https://test.com\">Java</a> programming</div>";
			try (var executor = Executors.newFixedThreadPool(threadCount)) {
				var results = new ArrayList<Future<String>>();
				for (int i = 0; i < threadCount; i++) {
					results.add(executor.submit(() -> processor.process(input, createRequestContext())));
				}
				for (var result : results) {
					assertThat(result.get(5, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo(expected);
				}
			}
		}

		@Test
		@DisplayName("Should handle large documents efficiently")
		void shouldHandleLargeDocuments() {
			StringBuilder largeDoc = new StringBuilder("<div>");
			for (int i = 0; i < 1000; i++) {
				largeDoc.append("Learn Java and Python programming. ");
			}
			largeDoc.append("</div>");

			updateKeywords(List.of(
					new KW("https://python.com", "Python"),
					new KW("https://java.com", "Java")
			));

			long startTime = System.nanoTime();
			String result = processor.process(largeDoc.toString(), createRequestContext());
			long processingTime = (System.nanoTime() - startTime) / 1_000_000; // Convert to milliseconds

			assertThat(processingTime)
					.as("Processing time should be less than 1 second")
					.isLessThan(1000);

			assertThat(result)
					.contains("<a href=\"https://java.com\">Java</a>")
					.contains("<a href=\"https://python.com\">Python</a>")
					.startsWith("<div>")
					.endsWith("</div>");
		}
	}

	@Nested
	@DisplayName("Parameterized Tests")
	class ParameterizedTests {

		@ParameterizedTest
		@MethodSource("provideHtmlTestCases")
		@DisplayName("Should handle various HTML structures")
		void shouldHandleVariousHtmlStructures(String input, String expected) {
			updateKeywords(List.of(
					new KW("https://test.com", "Java")
			));

			String result = processor.process(input, createRequestContext());

			assertThat(result)
					.isEqualToIgnoringWhitespace(expected)
					.satisfies(processed -> {
						if (processed.contains("Java")) {
							assertThat(processed).contains("<a href=\"https://test.com\">");
						}
					});
		}

		static Stream<Arguments> provideHtmlTestCases() {
			return Stream.of(
					Arguments.of(
							"<div>Java</div>",
							"<div><a href=\"https://test.com\">Java</a></div>"
					),
					Arguments.of(
							"<div>Java<span>Java</span></div>",
							"<div><a href=\"https://test.com\">Java</a><span><a href=\"https://test.com\">Java</a></span></div>"
					)
			);
		}
	}

	@Nested
	@DisplayName("Word Boundary Tests")
	class WordBoundaryTests {

		@Test
		@DisplayName("Should not replace substrings of words when whole words only")
		void shouldNotReplaceSubstrings() {
			updateKeywords(List.of(
					new KW("https://test.com", "Java")
			));

			assertThat(processor.process("<div>JavaScript</div>", createRequestContext()))
					.isEqualToIgnoringWhitespace("<div>JavaScript</div>")
					.doesNotContain("<a href=");
		}

		@Test
		@DisplayName("Should replace substrings when whole words only is disabled")
		void shouldReplaceSubstringsWhenConfigured() {
			ProcessingConfig config = ProcessingConfig.DEFAULT.toBuilder()
					.wholeWordsOnly(false)
					.build();

			KeywordLinkProcessor nonWholeWordProcessor = javaProcessor(config);

			assertThat(nonWholeWordProcessor.process("<div>JavaScript</div>", createRequestContext()))
					.contains("<a href=\"https://test.com\">Java</a>Script");
		}

		@Test
		@DisplayName("Should handle words with punctuation correctly")
		void shouldHandleWordPunctuation() {
			updateKeywords(List.of(
					new KW("https://test.com", "Java")
			));

			String result = processor.process("<div>Java, Java. Java! Java? Java; Java:</div>", createRequestContext());

			assertThat(result)
					.contains("<a href=\"https://test.com\">Java</a>,")
					.contains("<a href=\"https://test.com\">Java</a>.")
					.contains("<a href=\"https://test.com\">Java</a>!")
					.contains("<a href=\"https://test.com\">Java</a>?")
					.contains("<a href=\"https://test.com\">Java</a>;")
					.contains("<a href=\"https://test.com\">Java</a>:");
		}

		@Test
		@DisplayName("Should handle special cases")
		void shouldHandleSpecialCases() {
			updateKeywords(List.of(
					new KW("https://test.com", "Java")
			));

			assertThat(processor.process("<div>JavaBean</div>", createRequestContext()))
					.isEqualToIgnoringWhitespace("<div>JavaBean</div>");

			assertThat(processor.process("<div>jquery.Java()</div>", createRequestContext()))
					.isEqualToIgnoringWhitespace("<div>jquery.<a href=\"https://test.com\">Java</a>()</div>");
		}
	}

	@Nested
	@DisplayName("Case Sensitivity Tests")
	class CaseSensitivityTests {

		@Test
		@DisplayName("Should match case-insensitively by default")
		void shouldMatchCaseInsensitivelyByDefault() {
			updateKeywords(List.of(
					new KW("https://test.com", "Java")
			));

			String result = processor.process("<div>java JAVA Java jAVa</div>", createRequestContext());

			assertThat(result)
					.contains("<a href=\"https://test.com\">java</a>")
					.contains("<a href=\"https://test.com\">JAVA</a>")
					.contains("<a href=\"https://test.com\">Java</a>")
					.contains("<a href=\"https://test.com\">jAVa</a>");
		}

		@Test
		@DisplayName("Should match case-sensitively when configured")
		void shouldMatchCaseSensitively() {
			ProcessingConfig caseSensitiveConfig = ProcessingConfig.DEFAULT.toBuilder()
					.caseSensitive(true)
					.wholeWordsOnly(true)
					.build();

			KeywordLinkProcessor sensitiveProcessor = javaProcessor(caseSensitiveConfig);

			String result = sensitiveProcessor.process("<div>java JAVA Java jAVa</div>", createRequestContext());

			assertThat(result)
					.contains("<a href=\"https://test.com\">Java</a>")
					.doesNotContain("<a href=\"https://test.com\">java</a>")
					.doesNotContain("<a href=\"https://test.com\">JAVA</a>")
					.doesNotContain("<a href=\"https://test.com\">jAVa</a>");
		}

		@Test
		@DisplayName("Should preserve original case when replacing")
		void shouldPreserveOriginalCase() {
			updateKeywords(List.of(
					new KW("https://test.com", "Java")
			));

			String result = processor.process("<div>JAVA Java java</div>", createRequestContext());

			assertThat(result)
					.contains("<a href=\"https://test.com\">JAVA</a>")
					.contains("<a href=\"https://test.com\">Java</a>")
					.contains("<a href=\"https://test.com\">java</a>");
		}

		@Test
		@DisplayName("Should handle mixed case keywords")
		void shouldHandleMixedCaseKeywords() {
			updateKeywords(List.of(
					new KW("https://test.com", "Java", "JAVA", "java")
			));

			String result = processor.process("<div>Java JAVA java</div>", createRequestContext());

			// All should be matched since it's case insensitive by default
			assertThat(result)
					.contains("<a href=\"https://test.com\">Java</a>")
					.contains("<a href=\"https://test.com\">JAVA</a>")
					.contains("<a href=\"https://test.com\">java</a>");
		}
	}

	@Test
	void remove_multiple_keywords() {
		updateKeywords(List.of(
				new KW("https://java.net", "java"),
				new KW("https://condation.com", "CondationCMS")
		));

		var result = processor.process("<div>CondationCMS is build on java!</div>", createRequestContext());
		result = result.replaceAll("\\n", "");

		assertThat(result)
				.isEqualToIgnoringWhitespace("<div><a href=\"https://condation.com\">CondationCMS</a> is build on <a href=\"https://java.net\">java</a>!</div>");
	}

	@Test
	void remove_combined_keywords() {
		updateKeywords(List.of(
				new KW("https://java.net", "java is create")
		));

		var result = processor.process("<div>CondationCMS is build on java because java is create!</div>", createRequestContext());
		result = result.replaceAll("\\n", "");

		assertThat(result)
				.isEqualToIgnoringWhitespace("<div>CondationCMS is build on java because <a href=\"https://java.net\">java is create</a>!</div>");
	}

	@Test
	void doesnt_replace_current_node() {
		updateKeywords(List.of(
				new KW("/java", "CondationCMS")
		));

		var result = processor.process("<div>CondationCMS is build on java because java is create!</div>", createRequestContext("java/index.md"));
		result = result.replaceAll("\\n", "");

		assertThat(result)
				.isEqualToIgnoringWhitespace("<div>CondationCMS is build on java because java is create!</div>");
	}

	@RepeatedTest(5)
	void issue_in_demo() {
		updateKeywords(List.of(
				new KW("https://condation.com", "CondationCMS"),
				new KW("https://categories/orange", "Orange"),
				new KW("https://categories/red", "Red"),
				new KW("https://categories/blue", "Blue")
		));

		var result = processor.process("<p>CondationCMS is blue, orange or red</p>", createRequestContext("/index.md"));
		result = result.replaceAll("\\n", "");

		assertThat(result)
				.isEqualToIgnoringWhitespace("<p><a href=\"https://condation.com\">CondationCMS</a> is <a href=\"https://categories/blue\">blue</a>, <a href=\"https://categories/orange\">orange</a> or <a href=\"https://categories/red\">red</a></p>");
	}
}
