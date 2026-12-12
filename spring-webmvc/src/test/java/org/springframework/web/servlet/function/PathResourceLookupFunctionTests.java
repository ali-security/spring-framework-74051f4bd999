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

package org.springframework.web.servlet.function;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Optional;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.web.servlet.handler.PathPatternsTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

/**
 * @author Arjen Poutsma
 */
class PathResourceLookupFunctionTests {

	@Test
	void normal() throws Exception {
		ClassPathResource location = new ClassPathResource("org/springframework/web/servlet/function/");
		PathResourceLookupFunction function = new PathResourceLookupFunction("/resources/**", location);
		ServerRequest request = initRequest("GET", "/resources/response.txt");

		Optional<Resource> result = function.apply(request);
		assertThat(result.isPresent()).isTrue();

		File expected = new ClassPathResource("response.txt", getClass()).getFile();
		assertThat(result.get().getFile()).isEqualTo(expected);
	}

	@Test
	void subPath() throws Exception {
		ClassPathResource location = new ClassPathResource("org/springframework/web/servlet/function/");
		PathResourceLookupFunction function = new PathResourceLookupFunction("/resources/**", location);
		ServerRequest request = initRequest("GET", "/resources/child/response.txt");

		Optional<Resource> result = function.apply(request);
		assertThat(result.isPresent()).isTrue();

		File expected = new ClassPathResource("org/springframework/web/servlet/function/child/response.txt").getFile();
		assertThat(result.get().getFile()).isEqualTo(expected);
	}

	@Test
	void notFound() {
		ClassPathResource location = new ClassPathResource("org/springframework/web/reactive/function/server/");
		PathResourceLookupFunction function = new PathResourceLookupFunction("/resources/**", location);
		ServerRequest request = initRequest("GET", "/resources/foo.txt");

		Optional<Resource> result = function.apply(request);
		assertThat(result.isPresent()).isFalse();
	}

	@Test
	void encodedPathTraversal() throws Exception {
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
	void protectedDirectoriesAreCaseInsensitive() throws Exception {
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
		ServerRequest request = initRequest("GET", requestPath);

		assertThat(function.apply(request)).isNotPresent();
	}

	@Test
	void symbolicLinkPathTraversal(@TempDir Path tempDir) throws Exception {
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
		Optional<Resource> result = function.apply(initRequest("GET", "/resources/link/public.txt"));
		assertThat(result).isPresent();
		assertThat(result.get().isReadable()).isTrue();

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
	void composeResourceLookupFunction() throws Exception {
		ClassPathResource defaultResource = new ClassPathResource("response.txt", getClass());

		Function<ServerRequest, Optional<Resource>> lookupFunction =
				new PathResourceLookupFunction("/resources/**",
						new ClassPathResource("org/springframework/web/servlet/function/"));

		Function<ServerRequest, Optional<Resource>> customLookupFunction =
				lookupFunction.andThen((Optional<Resource> optionalResource) -> {
					if (optionalResource.isPresent()) {
						return optionalResource;
					}
					else {
						return Optional.of(defaultResource);
					}
				});

		ServerRequest request = initRequest("GET", "/resources/foo");

		Optional<Resource> result = customLookupFunction.apply(request);
		assertThat(result.isPresent()).isTrue();

		assertThat(result.get().getFile()).isEqualTo(defaultResource.getFile());
	}

	private ServerRequest initRequest(String httpMethod, String requestUri) {
		return new DefaultServerRequest(
				PathPatternsTestUtils.initRequest(httpMethod, requestUri, true),
				Collections.emptyList());
	}

}
