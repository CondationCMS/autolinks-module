package com.condation.cms.modules.autolinks;

/*-
 * #%L
 * autolinks-module
 * %%
 * Copyright (C) 2024 - 2026 CondationCMS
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

import com.condation.cms.test.e2e.CMSServerExtension;
import com.condation.cms.test.e2e.HttpUtil;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.zip.ZipInputStream;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import static org.assertj.core.api.Assertions.assertThat;

class AutolinksIT {
	private static String baseUrl;

	@RegisterExtension
	static final CMSServerExtension SERVER = prepareServer();

	private static CMSServerExtension prepareServer() {
		Path archive = Path.of(System.getProperty("autolinks.archive")).toAbsolutePath();
		try (var http = loopbackPort(); var ipc = loopbackPort()) {
			Path home = Files.createTempDirectory(archive.getParent(), "cms-it-");
			baseUrl = "http://127.0.0.1:" + http.getLocalPort();
			Files.writeString(home.resolve("server.toml"), """
					env = "dev"
					[server]
					ip = "127.0.0.1"
					port = %d
					[ipc]
					port = %d
					password = "%s"
					""".formatted(http.getLocalPort(), ipc.getLocalPort(), UUID.randomUUID()));
			Path fixture = Path.of(AutolinksIT.class.getResource("/cms-it").toURI());
			try (var files = Files.walk(fixture)) {
				for (Path file : files.filter(Files::isRegularFile).toList()) {
					Path target = home.resolve(fixture.relativize(file));
					Files.createDirectories(target.getParent());
					Files.copy(file, target);
				}
			}
			Path site = home.resolve("hosts/test/site.toml");
			Files.createDirectories(home.resolve("themes/test/assets"));
			Files.writeString(site, Files.readString(site).replace("BASE_URL", baseUrl));
			install(archive, home.resolve("modules"));
			return new CMSServerExtension(home.toString());
		} catch (Exception ex) {
			throw new IllegalStateException("Cannot prepare CMS test server", ex);
		}
	}

	private static ServerSocket loopbackPort() throws IOException {
		return new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
	}

	private static void install(Path archive, Path modules) throws IOException {
		try (var zip = new ZipInputStream(Files.newInputStream(archive))) {
			for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
				Path path = modules.resolve(entry.getName()).normalize();
				if (!path.startsWith(modules)) {
					throw new IOException("Invalid module archive entry " + entry.getName());
				}
				if (!entry.isDirectory()) {
					Files.createDirectories(path.getParent());
					Files.copy(zip, path);
				}
			}
		}
	}

	private Element page(String path) throws Exception {
		return Jsoup.parse(HttpUtil.fetchText(baseUrl + path)).expectFirst("main");
	}

	@Test
	void rendersMarkdownWithArticleAndConfiguredLinks() throws Exception {
		var main = page("/");
		assertThat(main.select("p a").eachAttr("href")).containsExactly("/java", "/manual");
		assertThat(main.select("a[href=/java]").text()).isEqualTo("Java");
		for (String selector : new String[] {"h1", "code", ".promo", "[data-no-autolinks]"}) {
			var excluded = main.expectFirst(selector);
			assertThat(excluded.text()).isEqualTo("Java");
			assertThat(excluded.select("a")).isEmpty();
		}
	}

	@Test
	void countsManualMarkdownLinksAndUsesArticlePriority() throws Exception {
		var main = page("/links");
		assertThat(main.select("a").eachText()).containsExactly("ÄPFEL", "Anleitung");
		assertThat(main.select("a").eachAttr("href")).containsExactly("/java", "/manual");
	}

	@Test
	void skipsSelfLinksButStillLinksOtherKeywords() throws Exception {
		var main = page("/java");
		assertThat(main.text()).contains("Java");
		assertThat(main.select("a").eachAttr("href")).containsExactly("/manual");
	}

	@Test
	void respectsDisabledFrontmatter() throws Exception {
		var main = page("/disabled");
		assertThat(main.text()).contains("Java Handbuch");
		assertThat(main.select("a")).isEmpty();
	}
}
