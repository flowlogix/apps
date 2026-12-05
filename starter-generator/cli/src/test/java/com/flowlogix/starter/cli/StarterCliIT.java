/*
 * Copyright (C) 2011-2026 Flow Logix, Inc. All Rights Reserved.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.flowlogix.starter.cli;

import com.flowlogix.starter.cli.StarterCli.Result.Created;
import com.flowlogix.starter.cli.StarterCli.Result.DryRun;
import com.flowlogix.starter.common.ArchetypeMetadata;
import com.flowlogix.starter.common.DownloadRequest;
import com.flowlogix.starter.common.StarterParameters;
import io.quarkus.test.junit.main.LaunchResult;
import io.quarkus.test.junit.main.QuarkusMainLauncher;
import io.quarkus.test.junit.main.QuarkusMainTest;
import jakarta.json.bind.JsonbBuilder;
import jakarta.ws.rs.core.MediaType;
import lombok.SneakyThrows;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import static java.net.HttpURLConnection.HTTP_BAD_REQUEST;
import static java.net.HttpURLConnection.HTTP_INTERNAL_ERROR;
import static java.net.HttpURLConnection.HTTP_OK;
import static java.util.function.Predicate.not;
import static org.assertj.core.api.Assertions.assertThat;

@QuarkusMainTest
class StarterCliIT {
    /**
     * The matrix parameters of a request, from its path or from a curl command, by name: what the generator
     * sees, independent of the parameters' order and of the generator's address.
     */
    private static Map<String, String> parameters(String request) {
        String path = request.contains("\"http") ? request.substring(request.indexOf("\"http") + 1,
                request.indexOf('"', request.indexOf("\"http") + 1)) : request;
        // values are percent-encoded, so the first ';' starts the parameters
        String matrix = path.contains(";") ? path.substring(path.indexOf(';') + 1) : "";
        return Stream.of(matrix.split(";")).filter(not(String::isEmpty))
                .map(parameter -> parameter.split("=", 2))
                .collect(Collectors.toMap(parameter -> parameter[0],
                        parameter -> URLDecoder.decode(parameter[1], StandardCharsets.UTF_8)));
    }

    private static LaunchResult generate(QuarkusMainLauncher launcher, URI generatorUrl, Path dir, String... options) {
        return launcher.launch(Stream.concat(Stream.of("-g", "com.acme", "-a", "app", "-o", dir.toString(),
                "--generator-url", generatorUrl.toString()), Stream.of(options)).toArray(String[]::new));
    }

    @Test
    void createsTheProjectFromTheOptionsGiven(QuarkusMainLauncher launcher, @TempDir Path dir) throws IOException {
        try (var generator = new GeneratorStub(HTTP_OK, MediaType.APPLICATION_OCTET_STREAM,
                GeneratorStub.archive("app/pom.xml", "app/mvnw"))) {
            LaunchResult result = generate(launcher, generator.url(), dir.resolve("out"), "--baseType", "glassfish",
                    "--useShiro");

            assertThat(result.exitCode()).as(result.getErrorOutput()).isZero();
            assertThat(generator.getRequests()).hasSize(1).first().extracting(StarterCliIT::parameters)
                    .asInstanceOf(InstanceOfAssertFactories.MAP).containsExactlyInAnyOrderEntriesOf(Map.of(
                            StarterParameters.GROUP, "com.acme", StarterParameters.ARTIFACT, "app",
                            "baseType", "glassfish", "useShiro", "true"));
            assertThat(generator.getRequests().getFirst()).startsWith("/sg/api/generate/;");
            assertThat(dir.resolve("out/app/pom.xml")).hasContent("app/pom.xml");
            assertThat(dir.resolve("out/app/mvnw")).isExecutable();
            assertThat(result.getOutput()).contains("Created ");
        }
    }

    @Test
    void encodesMatrixParameterValues(QuarkusMainLauncher launcher, @TempDir Path dir) throws IOException {
        String version = "1.0 preview;next=value/part%done";
        try (var generator = new GeneratorStub(HTTP_OK, MediaType.APPLICATION_OCTET_STREAM,
                GeneratorStub.archive("app/pom.xml"))) {
            LaunchResult result = generate(launcher, generator.url(), dir, "--projectVersion", version);

            assertThat(result.exitCode()).as(result.getErrorOutput()).isZero();
            assertThat(generator.getRequests()).hasSize(1).first().extracting(StarterCliIT::parameters)
                    .asInstanceOf(InstanceOfAssertFactories.MAP).containsEntry("version", version);
        }
    }

    @Test
    void printsOnlyTheResultAsJson(QuarkusMainLauncher launcher, @TempDir Path dir) throws IOException {
        try (var generator = new GeneratorStub(HTTP_OK, MediaType.APPLICATION_OCTET_STREAM,
                GeneratorStub.archive("app/pom.xml"))) {
            LaunchResult result = generate(launcher, generator.url(), dir.resolve("my apps"), "--json");

            String project = dir.resolve("my apps/app").toString();
            assertThat(fromJson(result, Created.class)).isEqualTo(new Created(project, nextStep(project)));
        }
    }

    @Test
    void printsTheDryRunAsJson(QuarkusMainLauncher launcher, @TempDir Path dir) {
        LaunchResult result = generate(launcher, URI.create("https://example.com/sg/"), dir.resolve("my apps"),
                "--dry-run", "--json");

        String project = dir.resolve("my apps/app").toString();
        assertThat(fromJson(result, DryRun.class)).isEqualTo(new DryRun(project,
                "curl -o \"app.zip\" \"https://example.com/sg/api/generate/;group=com.acme;artifact=app\"",
                "mkdir -p %1$s && unzip -q app.zip -d %1$s && rm app.zip".formatted(
                        DownloadRequest.shellQuote(dir.resolve("my apps").toString())), nextStep(project)));
        assertThat(result.getOutput()).as("In the order the commands run")
                .containsSubsequence("projectDir", "curlCommand", "unpackCommand", "nextStep");
    }

    @Test
    @SuppressWarnings("unchecked")
    void printsTheHelpAsJson(QuarkusMainLauncher launcher) throws IOException {
        byte[] parameters = json("{\"key\":\"baseType\",\"defaultValue\":\"payara\",\"validationRegex\":\"base|payara\"}",
                "{\"key\":\"version\",\"defaultValue\":\"1.x-SNAPSHOT\"}",
                "{\"key\":\"useShiro\",\"defaultValue\":\"true\",\"flag\":true}");
        try (var generator = new GeneratorStub(HTTP_OK, MediaType.APPLICATION_JSON, parameters)) {
            LaunchResult result = launcher.launch("--help", "--json", "--generator-url", generator.url().toString());

            assertThat(fromJson(result, Map.class)).containsAllEntriesOf(Map.of(
                    StarterParameters.GROUP, Map.of("default", StarterParameters.DEFAULT_GROUP),
                    "baseType", Map.of("default", "payara", "pattern", "base|payara"),
                    "projectVersion", Map.of("default", "1.x-SNAPSHOT"),
                    "useShiro", Map.of("default", "true", "flag", true)));
        }
    }

    @Test
    void failsToPrintHelpAsJsonWithoutTheDefaults(QuarkusMainLauncher launcher) throws IOException {
        try (var generator = new GeneratorStub(HTTP_INTERNAL_ERROR, "text/plain", new byte[0])) {
            LaunchResult result = launcher.launch("--help", "--json", "--generator-url", generator.url().toString());

            assertThat(result.exitCode()).isEqualTo(1);
            assertThat(result.getOutput()).isBlank();
        }
    }

    private static String nextStep(String project) {
        return "cd %s && ./mvnw verify".formatted(DownloadRequest.shellQuote(project));
    }

    @SneakyThrows
    private static <T> T fromJson(LaunchResult result, Class<T> type) {
        assertThat(result.exitCode()).as(result.getErrorOutput()).isZero();
        try (var jsonb = JsonbBuilder.create()) {
            return jsonb.fromJson(result.getOutput(), type);
        }
    }

    private static byte[] json(String... parameters) {
        return ("[" + String.join(",", parameters) + "]").getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void helpUsesDefaultsFromSelectedServer(QuarkusMainLauncher launcher) throws IOException {
        byte[] parameters = json("{\"key\":\"packagingType\",\"defaultValue\":\"ear\"}",
                "{\"key\":\"useShiro\",\"defaultValue\":\"false\",\"flag\":true}",
                "{\"key\":\"shiroVersion\",\"defaultValue\":\"server-shiro\"}",
                "{\"key\":\"archetypeVersion\",\"defaultValue\":\"160\"}");
        try (var generator = new GeneratorStub(HTTP_OK, MediaType.APPLICATION_JSON, parameters)) {
            LaunchResult result = launcher.launch("--generator-url", generator.url().toString(), "--help");
            String help = result.getOutput();

            assertThat(result.exitCode()).as(result.getErrorOutput()).isZero();
            assertThat(ArchetypeMetadata.bundled().properties()).isNotEmpty().allSatisfy(property ->
                    assertThat(help).contains("--" + StarterParameters.optionName(property.key())));
            assertThat(help).containsPattern("--packagingType=<value>\\s+default: ear")
                    .containsPattern("--useShiro\\[=<true\\|false>]\\s+default: false")
                    .containsPattern("--shiroVersion=<value>\\s+default: server-shiro")
                    .contains("Base Java package (default: <group>.<artifact>)")
                    .containsPattern("--archetypeVersion=<version>\\s+Version of the starter archetype \\(default: 160\\)")
                    .doesNotContain("default: war", "default: true",
                            "default: " + StarterParameters.defaultValue(ArchetypeMetadata.bundled(), "shiroVersion"));
            assertThat(generator.getRequests()).containsExactly("/sg/api/parameters");
        }
    }

    @Test
    void helpOmitsUnavailableDefaultsButKeepsOptionsAndValidation(QuarkusMainLauncher launcher) throws IOException {
        try (var generator = new GeneratorStub(HTTP_INTERNAL_ERROR, "text/plain", new byte[0])) {
            LaunchResult result = launcher.launch("--help", "--generator-url", generator.url().toString());

            assertThat(result.exitCode()).isZero();
            assertThat(result.getOutput()).contains("--shiroVersion=<value>", "--useShiro[=<true|false>]",
                            "must match base|infra|payara|glassfish|quarkus")
                    .doesNotContain("default: war", "default: true",
                            "default: " + StarterParameters.defaultValue(ArchetypeMetadata.bundled(), "shiroVersion"));
            assertThat(result.getErrorOutput()).contains("Warning: server parameters unavailable",
                    "using the options built into this version");
        }
    }

    @Test
    void offersOptionsAddedToTheServerSinceThisBuild(QuarkusMainLauncher launcher, @TempDir Path dir) throws IOException {
        byte[] parameters = json("{\"key\":\"usePrimeFacesExt\",\"defaultValue\":\"false\",\"flag\":true}",
                "{\"key\":\"theme\",\"validationRegex\":\"light|dark\"}");
        try (var generator = new GeneratorStub(HTTP_OK, MediaType.APPLICATION_JSON, parameters)) {
            LaunchResult result = launcher.launch("-o", dir.toString(), "--generator-url", generator.url().toString(),
                    "--useprimefacesext", "--THEME", "dark", "--dry-run");

            assertThat(result.exitCode()).as(result.getErrorOutput()).isZero();
            assertThat(parameters(result.getOutput())).containsEntry("usePrimeFacesExt", "true")
                    .containsEntry("theme", "dark");
            assertThat(generator.getRequests()).containsExactly("/sg/api/parameters");

            result = launcher.launch("--generator-url", generator.url().toString(), "--help");
            assertThat(result.getOutput()).containsPattern("--usePrimeFacesExt\\[=<true\\|false>]\\s+default: false")
                    .containsPattern("--theme=<value>\\s+must match light\\|dark");
        }
    }

    @Test
    void rejectsOptionsUnknownToTheServerToo(QuarkusMainLauncher launcher, @TempDir Path dir) throws IOException {
        try (var generator = new GeneratorStub(HTTP_OK, MediaType.APPLICATION_JSON, json())) {
            LaunchResult result = launcher.launch("-o", dir.toString(), "--generator-url", generator.url().toString(),
                    "--useNothing", "--dry-run");

            assertThat(result.exitCode()).isEqualTo(2);
            assertThat(result.getErrorOutput()).contains("Unknown option: '--useNothing'");
        }
    }

    @Test
    void ignoresCaseOfOptionsAndFlagValues(QuarkusMainLauncher launcher, @TempDir Path dir) {
        LaunchResult result = launcher.launch("-o", dir.toString(), "--BASETYPE", "glassfish", "--useshiro=FALSE",
                "--DRY-RUN");

        assertThat(result.exitCode()).as(result.getErrorOutput()).isZero();
        assertThat(parameters(result.getOutput())).containsEntry("baseType", "glassfish")
                .containsEntry("useShiro", "false");
    }

    @Test
    void helpDoesNotShowLatestDefaultsForAnotherArchetypeVersion(QuarkusMainLauncher launcher) throws IOException {
        try (var generator = new GeneratorStub(HTTP_OK, "text/plain", new byte[0])) {
            LaunchResult result = launcher.launch("--help", "--generator-url", generator.url().toString(),
                    "--archetypeVersion", "157");

            assertThat(result.exitCode()).isZero();
            assertThat(result.getErrorOutput()).contains("defaults omitted for an explicitly selected archetype version");
            assertThat(generator.getRequests()).isEmpty();
        }
    }

    @Test
    void printsTheBuildVersion(QuarkusMainLauncher launcher) {
        LaunchResult result = launcher.launch("--version");

        assertThat(result.exitCode()).as(result.getErrorOutput()).isZero();
        assertThat(result.getOutput().strip()).matches("jstarter \\S+").doesNotContain("${");
    }

    @Test
    void leavesOmittedOptionsToTheServer(QuarkusMainLauncher launcher, @TempDir Path dir) {
        LaunchResult result = launcher.launch("-o", dir.toString(), "--dry-run");

        assertThat(result.exitCode()).as(result.getErrorOutput()).isZero();
        assertThat(result.getOutput()).contains("curl -o \"" + StarterParameters.DEFAULT_ARTIFACT + ".zip\" \"");
        assertThat(parameters(result.getOutput())).isEmpty();
    }

    @Test
    void packagingTypeAliases(QuarkusMainLauncher launcher, @TempDir Path dir) {
        LaunchResult result = launcher.launch("-o", dir.toString(), "--ear", "--dry-run");
        assertThat(result.exitCode()).as(result.getErrorOutput()).isZero();
        assertThat(parameters(result.getOutput())).containsEntry("packagingType", "ear");

        result = launcher.launch("-o", dir.toString(), "--jar", "--war", "--dry-run");
        assertThat(result.exitCode()).isEqualTo(2);
        assertThat(result.getErrorOutput()).contains("mutually exclusive");
    }

    @Test
    void baseTypeAliases(QuarkusMainLauncher launcher, @TempDir Path dir) {
        LaunchResult result = launcher.launch("-o", dir.toString(), "--quarkus", "--dry-run");
        assertThat(result.exitCode()).as(result.getErrorOutput()).isZero();
        assertThat(parameters(result.getOutput())).containsEntry("baseType", "quarkus");

        result = launcher.launch("-o", dir.toString(), "--infra", "--baseType", "base", "--dry-run");
        assertThat(result.exitCode()).isEqualTo(2);
        assertThat(result.getErrorOutput()).contains("--base, --infra, --quarkus and --baseType are mutually exclusive");
    }

    @Test
    void appendsDownloadPathToCustomBaseUrl(QuarkusMainLauncher launcher, @TempDir Path dir) {
        LaunchResult result = launcher.launch("-o", dir.toString(), "--generator-url",
                "https://example.com/custom", "--dry-run");

        assertThat(result.exitCode()).as(result.getErrorOutput()).isZero();
        assertThat(result.getOutput()).contains("\"https://example.com/custom/api/generate\"");
    }

    @Test
    void showsWhyTheGeneratorRejectedTheRequest(QuarkusMainLauncher launcher, @TempDir Path dir) throws IOException {
        byte[] reason = "Invalid baseType 'foo': must match base|infra|payara|glassfish".getBytes(StandardCharsets.UTF_8);
        try (var generator = new GeneratorStub(HTTP_BAD_REQUEST, "text/plain", reason)) {
            LaunchResult result = generate(launcher, generator.url(), dir, "--baseType", "foo");

            assertThat(result.exitCode()).isEqualTo(2);
            assertThat(result.getErrorOutput()).contains("The generator rejected the request (HTTP 400).",
                    "Invalid baseType 'foo'");
        }
    }

    @Test
    void showsWhyTheGeneratorFailed(QuarkusMainLauncher launcher, @TempDir Path dir) throws IOException {
        byte[] output = "BUILD FAILURE".getBytes(StandardCharsets.UTF_8);
        try (var generator = new GeneratorStub(HTTP_INTERNAL_ERROR, "text/plain", output)) {
            LaunchResult result = generate(launcher, generator.url(), dir);

            assertThat(result.exitCode()).isEqualTo(1);
            assertThat(result.getErrorOutput()).contains("The generator failed (HTTP 500).", "BUILD FAILURE");
            assertThat(dir.resolve("app")).doesNotExist();
        }
    }

    @Test
    void failsWhenTheGeneratorCannotBeReached(QuarkusMainLauncher launcher, @TempDir Path dir) throws IOException {
        URI url;
        try (var generator = new GeneratorStub(HTTP_OK, MediaType.APPLICATION_OCTET_STREAM, new byte[0])) {
            url = generator.url();
        }
        LaunchResult result = generate(launcher, url, dir);

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.getErrorOutput()).contains("Could not reach the generator at "
            + DownloadRequest.apiEndpoint(url.toString()));
    }

    @Test
    void refusesAnExistingProjectDirectory(QuarkusMainLauncher launcher, @TempDir Path dir) throws IOException {
        Files.createDirectory(dir.resolve("app"));
        try (var generator = new GeneratorStub(HTTP_OK, MediaType.APPLICATION_OCTET_STREAM,
                GeneratorStub.archive("app/pom.xml"))) {
            LaunchResult result = generate(launcher, generator.url(), dir);

            assertThat(result.exitCode()).isEqualTo(1);
            assertThat(result.getErrorOutput()).contains("already exists");
            assertThat(generator.getRequests()).isEmpty();
        }
    }

    @Test
    void refusesAnEntryOutsideTheOutputDirectory(QuarkusMainLauncher launcher, @TempDir Path dir) throws IOException {
        byte[] archive = GeneratorStub.archive("app/pom.xml", "../escaped.txt");
        try (var generator = new GeneratorStub(HTTP_OK, MediaType.APPLICATION_OCTET_STREAM, archive)) {
            LaunchResult result = generate(launcher, generator.url(), dir.resolve("out"));

            assertThat(result.exitCode()).isEqualTo(1);
            assertThat(result.getErrorOutput()).contains("Could not unpack the generated project");
            assertThat(dir.resolve("escaped.txt")).doesNotExist();
            assertThat(dir.resolve("out/app")).doesNotExist();
        }
    }
}
