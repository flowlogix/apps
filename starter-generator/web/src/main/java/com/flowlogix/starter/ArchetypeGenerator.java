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
package com.flowlogix.starter;

import com.flowlogix.starter.common.DownloadRequest;
import com.flowlogix.starter.common.ArchetypeMetadata;
import com.flowlogix.starter.common.Shell;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.NonNull;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.Semaphore;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.lang.model.SourceVersion;
import static com.flowlogix.starter.common.StarterParameters.ARCHETYPE_VERSION;
import static com.flowlogix.starter.common.StarterParameters.DEFAULT_ARTIFACT;
import static com.flowlogix.starter.common.StarterParameters.DEFAULT_GROUP;
import static com.flowlogix.starter.common.StarterParameters.DEFAULTS;
import static com.flowlogix.starter.common.StarterParameters.defaultValue;
import static com.flowlogix.util.Streams.readString;
import static java.util.function.Predicate.not;

@Slf4j
@ApplicationScoped
public class ArchetypeGenerator {
    private static final String LATEST = "LATEST";
    private static final Pattern PACKAGE_SEPARATOR = Pattern.compile("\\.");
    /// Characters, and the empty place before a leading digit, that need an underscore in a package name
    private static final Pattern INVALID_IN_PACKAGE = Pattern.compile("[^a-z0-9_]|^(?=[0-9])");
    private final Semaphore semaphore;
    private final String jvmOptions;

    public record Parameter(@NonNull String key, String value) { }
    public record ReturnValue(Path temporaryPath, int status, boolean suppressed, String output) implements AutoCloseable {
        @Override
        public void close() {
            cleanup(temporaryPath);
        }
    }

    @SuppressWarnings("unused")
    public ArchetypeGenerator() {
        this(1, "-Xmx256m");
    }

    @Inject
    public ArchetypeGenerator(@ConfigProperty(name = "com.flowlogix.starter.generator-threads", defaultValue = "4")
                              int generatorThreads,
                              @ConfigProperty(name = "com.flowlogix.starter.jvm-options", defaultValue = "-Xmx256m")
                              String jvmOptions) {
        log.debug("Generator threads: {}", generatorThreads);
        semaphore = new Semaphore(generatorThreads);
        this.jvmOptions = jvmOptions;
    }

    @SneakyThrows({IOException.class, InterruptedException.class})
    public ReturnValue generateArchetype(ArchetypeMetadata archetype, List<Parameter> inputParameters) {
        log.debug("Available Permits: {}", semaphore.availablePermits());
        semaphore.acquire();
        Optional<Path> rootMavenPath = Optional.empty();
        try {
            Path temporaryPath = getTemporaryPath();
            rootMavenPath = Optional.of(temporaryPath.resolve(".mvn"));
            Files.writeString(rootMavenPath.get().resolve("jvm.config"),
                    jvmOptions + System.lineSeparator());
            String projectDirectory = temporaryPath.toString();
            List<String> options = generateMavenCommandLine(archetype, inputParameters, projectDirectory);
            log.debug("Options: {}", options);
            var builder = new ProcessBuilder().command(options).directory(temporaryPath.toFile());
            String userHome = System.getProperty("user.home");
            Path java25VersionPath = Path.of(userHome).resolve("var")
                    .resolve(System.getProperty("com.flowlogix.starter.java-version-file", "java-25-version"));
            if (java25VersionPath.toFile().exists()) {
                builder.environment().put("JAVA_HOME", "%s/.sdkman/candidates/java/%s"
                        .formatted(userHome, Files.readString(java25VersionPath).strip()));
            }
            try {
                var mavenProcess = builder.start();
                return new ReturnValue(temporaryPath, mavenProcess.waitFor(), false,
                        readString(mavenProcess.getInputStream()));
            } catch (IOException | IllegalStateException e) {
                log.debug("Failed to execute Maven process", e);
                return new ReturnValue(temporaryPath, -1, e instanceof IllegalStateException, e.getMessage());
            }
        } finally {
            rootMavenPath.ifPresent(ArchetypeGenerator::cleanup);
            semaphore.release();
        }
    }

    public static List<String> generateMavenCommandLine(ArchetypeMetadata archetype, List<Parameter> inputParameters,
                                                        String projectDirectory) {
        return Stream.concat(Stream.of("mvn", "archetype:generate"),
                extractParameters(archetype, inputParameters, projectDirectory).entrySet().stream()
                        .map(entry -> "-D%s=%s".formatted(entry.getKey(), entry.getValue()))).toList();
    }

    /// The Maven command line to paste into the given shell.
    public static String mavenCommand(ArchetypeMetadata archetype, List<Parameter> inputParameters, Shell shell) {
        return Stream.concat(Stream.of("mvn", "archetype:generate"),
                extractParameters(archetype, inputParameters, null).entrySet().stream()
                        .map(entry -> shell.quotedOption("-D" + entry.getKey(), entry.getValue())))
                .collect(Collectors.joining(" "));
    }

    static String cacheKey(ArchetypeMetadata archetype, List<Parameter> inputParameters) {
        var parameters = new TreeMap<>(extractParameters(archetype, inputParameters, null));
        // a new release of the archetype must not be served projects generated from the previous one
        resolveLatest(archetype, parameters);
        var defaults = defaults(archetype);
        archetype.properties().forEach(property -> parameters.remove(property.key(), defaults.get(property.key())));
        return DownloadRequest.curlCommand(DownloadRequest.url(DownloadRequest.endpoint(""), parameters), DEFAULT_ARTIFACT);
    }

    public static Map<String, String> defaults(ArchetypeMetadata archetype) {
        var defaults = new TreeMap<String, String>();
        archetype.properties().stream()
                .map(property -> new Parameter(property.key(), defaultValue(property)))
                .filter(parameter -> Objects.nonNull(parameter.value()))
                .forEach(parameter -> defaults.put(parameter.key(), parameter.value()));
        defaults.putAll(defaultOverrides(archetype));
        return defaults;
    }

    /// The generator's own defaults and the server's, which replace the archetype's
    private static Map<String, String> defaultOverrides(ArchetypeMetadata archetype) {
        var defaults = new TreeMap<>(DEFAULTS);
        defaults.putAll(archetype.overrides());
        return defaults;
    }

    @SneakyThrows(IOException.class)
    private static void cleanup(Path path) {
        try (var paths = Files.walk(path)) {
            paths.sorted(Comparator.reverseOrder()).forEach(ArchetypeGenerator::deleteFile);
        } catch (IllegalStateException e) {
            log.debug("Failed to cleanup path: {}", path, e);
        }
    }

    private static Map<String, String> extractParameters(ArchetypeMetadata archetype, List<Parameter> inputParameters,
                                                         String projectDirectory) {
        Map<String, String> parameters = new LinkedHashMap<>();
        parameters.put("archetypeGroupId", "com.flowlogix.archetypes");
        parameters.put("archetypeArtifactId", "starter");
        // shown as LATEST, so that a saved command stays current, see resolveLatest
        parameters.put(ARCHETYPE_VERSION, LATEST);
        parameters.put("interactiveMode", "false");
        if (projectDirectory != null) {
            parameters.put("maven.multiModuleProjectDirectory", projectDirectory);
            parameters.put("outputDirectory", projectDirectory);
        }
        parameters.put("groupId", DEFAULT_GROUP);
        parameters.put("artifactId", DEFAULT_ARTIFACT);
        // same defaults as the web page, so a bare request and the page produce the same project
        parameters.putAll(defaultOverrides(archetype));

        for (Parameter parameter : inputParameters) {
            if (parameter.value() != null && !parameter.value().isBlank()) {
                parameters.put(parameter.key(), parameter.value().trim());
            }
        }
        parameters.putIfAbsent("package", defaultPackage(parameters.get("groupId"), parameters.get("artifactId")));
        if (projectDirectory != null) {
            // the command the generator runs uses the archetype in use; the one shown stays LATEST
            resolveLatest(archetype, parameters);
        }
        return parameters;
    }

    /// Replaces LATEST with the version of the archetype in use, whose properties and defaults are offered,
    /// rather than whatever LATEST resolves to, so that the two always match. An explicitly requested version is kept.
    private static void resolveLatest(ArchetypeMetadata archetype, Map<String, String> parameters) {
        parameters.replace(ARCHETYPE_VERSION, LATEST, archetype.version());
    }

    /// The package of a project that is given none: its group and artifact, as a valid Java package name.
    private static String defaultPackage(String group, String artifact) {
        return PACKAGE_SEPARATOR.splitAsStream("%s.%s".formatted(group, artifact).toLowerCase(Locale.ROOT))
                .filter(not(String::isEmpty))
                .map(name -> INVALID_IN_PACKAGE.matcher(name).replaceAll("_"))
                .map(name -> SourceVersion.isName(name) ? name : name + "_")
                .collect(Collectors.joining("."));
    }

    private Path getTemporaryPath() throws IOException {
        Path path =  Files.createTempDirectory("starter-generator-project-");
        if (!path.resolve(".mvn").toFile().mkdirs()) {
            throw new IOException("Unable to create directory");
        }
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rwx------"));
        log.debug("Created temporary project directory: {}", path);
        return path;
    }

    @SneakyThrows(IOException.class)
    private static void deleteFile(Path path) {
        Files.delete(path);
    }

    static void createZipFile(Path sourceDirPath, OutputStream outputStream) throws IOException {
        try (var zipOutputStream = new ZipArchiveOutputStream(outputStream);
             var sourceDirPaths = Files.walk(sourceDirPath)) {
            sourceDirPaths.forEach(path -> addZipEntry(sourceDirPath, path, zipOutputStream));
        }
    }

    @SneakyThrows(IOException.class)
    @SuppressWarnings({"checkstyle:IllegalTokenText", "checkstyle:MagicNumber"})
    private static void addZipEntry(Path sourceDirPath, Path path, ZipArchiveOutputStream zipOutputStream) {
        String relativizedPath = sourceDirPath.relativize(path).toString();
        if (relativizedPath.isBlank()) {
            return;
        }
        boolean isDirectory = Files.isDirectory(path);
        ZipArchiveEntry zipEntry = isDirectory
                ? new ZipArchiveEntry(relativizedPath + "/")
                : new ZipArchiveEntry(relativizedPath);
        if (!isDirectory && Files.isExecutable(path)) {
            zipEntry.setUnixMode(0755);
        }
        zipOutputStream.putArchiveEntry(zipEntry);
        if (!isDirectory) {
            Files.copy(path, zipOutputStream);
        }
        zipOutputStream.closeArchiveEntry();
    }
}
