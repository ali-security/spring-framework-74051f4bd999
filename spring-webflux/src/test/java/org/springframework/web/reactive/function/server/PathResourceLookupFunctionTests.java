/*
 * Copyright 2002-2020 the original author or authors.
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

package org.springframework.web.reactive.function.server;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpMethod;
import org.springframework.web.testfixture.http.server.reactive.MockServerHttpRequest;
import org.springframework.web.testfixture.server.MockServerWebExchange;

import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

/**
 * @author Arjen Poutsma
 */
public class PathResourceLookupFunctionTests {

	@Test
	public void normal() throws Exception {
		ClassPathResource location = new ClassPathResource("org/springframework/web/reactive/function/server/");

		PathResourceLookupFunction
				function = new PathResourceLookupFunction("/resources/**", location);
		MockServerHttpRequest mockRequest = MockServerHttpRequest.get("https://localhost/resources/response.txt").build();
		ServerRequest request = new DefaultServerRequest(MockServerWebExchange.from(mockRequest), Collections.emptyList());
		Mono<Resource> result = function.apply(request);

		File expected = new ClassPathResource("response.txt", getClass()).getFile();
		StepVerifier.create(result)
				.expectNextMatches(resource -> {
					try {
						return expected.equals(resource.getFile());
					}
					catch (IOException ex) {
						return false;
					}
				})
				.expectComplete()
				.verify();
	}

	@Test
	public void subPath() throws Exception {
		ClassPathResource location = new ClassPathResource("org/springframework/web/reactive/function/server/");

		PathResourceLookupFunction function = new PathResourceLookupFunction("/resources/**", location);
		MockServerHttpRequest mockRequest = MockServerHttpRequest.get("https://localhost/resources/child/response.txt").build();
		ServerRequest request = new DefaultServerRequest(MockServerWebExchange.from(mockRequest), Collections.emptyList());
		Mono<Resource> result = function.apply(request);
		String path = "org/springframework/web/reactive/function/server/child/response.txt";
		File expected = new ClassPathResource(path).getFile();
		StepVerifier.create(result)
				.expectNextMatches(resource -> {
					try {
						return expected.equals(resource.getFile());
					}
					catch (IOException ex) {
						return false;
					}
				})
				.expectComplete()
				.verify();
	}

	@Test
	public void notFound() throws Exception {
		ClassPathResource location = new ClassPathResource("org/springframework/web/reactive/function/server/");

		PathResourceLookupFunction function = new PathResourceLookupFunction("/resources/**", location);
		MockServerHttpRequest mockRequest = MockServerHttpRequest.get("https://example.com").build();
		ServerRequest request = new DefaultServerRequest(MockServerWebExchange.from(mockRequest), Collections.emptyList());
		Mono<Resource> result = function.apply(request);
		StepVerifier.create(result)
				.expectComplete()
				.verify();
	}

	@Test
	public void encodedPathTraversal() throws Exception {
		// Use a location that must never be consulted: i.e. we're only testing upfront validations...
		Resource location = mock(Resource.class);
		given(location.createRelative(any())).willThrow(new AssertionError("Resource should not be resolved"));

		// Singly encoded
		testEncodedPathTraversal(location, "/resources/%2E%2E/testsecret/secret.txt");
		testEncodedPathTraversal(location, "/resources/%2E%2E%2Ftestsecret/secret.txt");

		// Doubly encoded
		testEncodedPathTraversal(location, "/resources/%252E%252E/testsecret/secret.txt");
		testEncodedPathTraversal(location, "/resources/%252E%252E%252Ftestsecret/secret.txt");
		testEncodedPathTraversal(location, "/resources/%252F%252F%252E%252E%252F%252F%252E%252E/testsecret/secret.txt");
	}

	@Test // CVE-2026-41843
	public void protectedDirectoriesAreCaseInsensitive() throws Exception {
		// Use a location that must never be consulted: i.e. we're only testing upfront validations...
		Resource location = mock(Resource.class);
		given(location.createRelative(any())).willThrow(new AssertionError("Resource should not be resolved"));

		testEncodedPathTraversal(location, "/resources/WEB-INF/web.xml");
		testEncodedPathTraversal(location, "/resources/web-inf/web.xml");
		testEncodedPathTraversal(location, "/resources/Web-Inf/web.xml");
		testEncodedPathTraversal(location, "/resources/META-INF/MANIFEST.MF");
		testEncodedPathTraversal(location, "/resources/meta-inf/manifest.mf");
		testEncodedPathTraversal(location, "/resources/Meta-Inf/MANIFEST.MF");
		testEncodedPathTraversal(location, "/resources/%77eb-inf/web.xml");
	}

	private void testEncodedPathTraversal(Resource location, String requestPath) {
		PathResourceLookupFunction function = new PathResourceLookupFunction("/resources/**", location);
		MockServerHttpRequest mockRequest = MockServerHttpRequest
				.method(HttpMethod.GET, URI.create("https://localhost" + requestPath)).build();
		ServerRequest request = new DefaultServerRequest(
				MockServerWebExchange.from(mockRequest), Collections.emptyList());

		StepVerifier.create(function.apply(request))
				.expectComplete()
				.verify();
	}

	@Test
	public void symbolicLinkPathTraversal(@TempDir Path tempDir) throws Exception {
		// <tempDir>/secret.txt lies outside the location <tempDir>/public/,
		// which contains a symbolic link <tempDir>/public/link -> <tempDir>/other
		Files.write(tempDir.resolve("secret.txt"), "secret".getBytes(StandardCharsets.UTF_8));
		Path otherDir = Files.createDirectory(tempDir.resolve("other"));
		Files.write(otherDir.resolve("public.txt"), "public".getBytes(StandardCharsets.UTF_8));
		Path publicDir = Files.createDirectory(tempDir.resolve("public"));
		try {
			Files.createSymbolicLink(publicDir.resolve("link"), otherDir);
		}
		catch (UnsupportedOperationException | IOException | SecurityException ex) {
			assumeTrue(false, "Symbolic links not supported: " + ex);
		}
		// The file system resolves "link/.." to <tempDir>, i.e. outside the location
		assumeTrue(Files.isReadable(publicDir.resolve("link").resolve("..").resolve("secret.txt")),
				"Symbolic link not followed before \"..\"");

		Resource location = new FileSystemResource(publicDir.toString() + "/");

		// Sanity check: a file reached through the symbolic link is resolved
		PathResourceLookupFunction function = new PathResourceLookupFunction("/resources/**", location);
		MockServerHttpRequest mockRequest = MockServerHttpRequest
				.method(HttpMethod.GET, URI.create("https://localhost/resources/link/public.txt")).build();
		ServerRequest request = new DefaultServerRequest(
				MockServerWebExchange.from(mockRequest), Collections.emptyList());
		StepVerifier.create(function.apply(request))
				.expectNextMatches(Resource::isReadable)
				.expectComplete()
				.verify();

		// "../" after the symbolic link must be rejected even if StringUtils#cleanPath
		// considers the path to be within the location
		testEncodedPathTraversal(location, "/resources/link/../secret.txt");
		testEncodedPathTraversal(location, "/resources/link/%2e%2e/secret.txt");
		testEncodedPathTraversal(location, "/resources/link/%2E%2E/secret.txt");
		testEncodedPathTraversal(location, "/resources/link/%2E%2E%2Fsecret.txt");
		testEncodedPathTraversal(location, "/resources/link%2F%2E%2E%2Fsecret.txt");
		testEncodedPathTraversal(location, "/resources/link/..%5Csecret.txt");
	}

	@Test
	public void composeResourceLookupFunction() throws Exception {
		ClassPathResource defaultResource = new ClassPathResource("response.txt", getClass());

		Function<ServerRequest, Mono<Resource>> lookupFunction =
				new PathResourceLookupFunction("/resources/**",
						new ClassPathResource("org/springframework/web/reactive/function/server/"));

		Function<ServerRequest, Mono<Resource>> customLookupFunction =
				lookupFunction.andThen(resourceMono -> resourceMono
								.switchIfEmpty(Mono.just(defaultResource)));

		MockServerHttpRequest mockRequest = MockServerHttpRequest.get("https://localhost/resources/foo").build();
		ServerRequest request = new DefaultServerRequest(MockServerWebExchange.from(mockRequest), Collections.emptyList());

		Mono<Resource> result = customLookupFunction.apply(request);
		StepVerifier.create(result)
				.expectNextMatches(resource -> {
					try {
						return defaultResource.getFile().equals(resource.getFile());
					}
					catch (IOException ex) {
						return false;
					}
				})
				.expectComplete()
				.verify();
	}

}
