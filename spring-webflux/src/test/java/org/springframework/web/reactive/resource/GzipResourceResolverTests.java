/*
 * Copyright 2002-2024 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.springframework.web.reactive.resource;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.web.reactive.resource.GzipSupport.GzippedFiles;
import org.springframework.web.testfixture.http.server.reactive.MockServerHttpRequest;
import org.springframework.web.testfixture.server.MockServerWebExchange;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for the deprecated {@link GzipResourceResolver}, which shares the
 * {@literal "Accept-Encoding"} parsing of {@link EncodedResourceResolver}.
 */
@SuppressWarnings("deprecation")
@ExtendWith(GzipSupport.class)
public class GzipResourceResolverTests {

	private static final Duration TIMEOUT = Duration.ofSeconds(5);


	private ResourceResolverChain resolver;

	private List<Resource> locations;


	@BeforeEach
	public void setup() {
		List<ResourceResolver> resolvers = new ArrayList<>();
		resolvers.add(new GzipResourceResolver());
		resolvers.add(new PathResourceResolver());
		this.resolver = new DefaultResourceResolverChain(resolvers);

		this.locations = new ArrayList<>();
		this.locations.add(new ClassPathResource("test/", getClass()));
	}


	@Test
	public void resolveGzipped(GzippedFiles gzippedFiles) {
		String file = "js/bar.js";
		gzippedFiles.create(file);

		Resource actual = resolve(file, "gzip");

		assertThat(actual.getDescription()).isEqualTo(getResource(file + ".gz").getDescription());
		assertThat(actual).isInstanceOf(HttpResource.class);
	}

	@Test  // gh-CVE-2026-22741
	public void resolveWithContentCodingAsSubstringIsNotAccepted(GzippedFiles gzippedFiles) {
		String file = "js/bar.js";
		gzippedFiles.create(file);

		List<String> hostileHeaders = Arrays.asList(
				"notgzip", "gzipx", "x-gzip", "gzip-9", "\"gzip\"", "not-gzip;q=1", "xgzip");

		for (String header : hostileHeaders) {
			Resource actual = resolve(file, header);

			assertThat(actual.getDescription()).as("Accept-Encoding: %s", header)
					.isEqualTo(getResource(file).getDescription());
			assertThat(actual).as("Accept-Encoding: %s", header).isNotInstanceOf(HttpResource.class);
		}
	}

	@Test  // gh-CVE-2026-22741
	public void resolveGzippedWithQualityValuesAndMultipleCodings(GzippedFiles gzippedFiles) {
		String file = "js/bar.js";
		gzippedFiles.create(file);

		List<String> acceptedHeaders = Arrays.asList(
				"gzip", "GZIP", "gzip;q=0.8", "deflate, gzip", "deflate, gzip;q=0.5 , identity");

		for (String header : acceptedHeaders) {
			Resource actual = resolve(file, header);

			assertThat(actual.getDescription()).as("Accept-Encoding: %s", header)
					.isEqualTo(getResource(file + ".gz").getDescription());
			assertThat(actual).as("Accept-Encoding: %s", header).isInstanceOf(HttpResource.class);
		}
	}

	private Resource resolve(String file, String acceptEncoding) {
		MockServerWebExchange exchange = MockServerWebExchange.from(
				MockServerHttpRequest.get("").header("Accept-Encoding", acceptEncoding));
		return this.resolver.resolveResource(exchange, file, this.locations).block(TIMEOUT);
	}

	private Resource getResource(String filePath) {
		return new ClassPathResource("test/" + filePath, getClass());
	}

}
