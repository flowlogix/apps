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

import com.flowlogix.starter.common.ArchetypeMetadata;
import com.flowlogix.starter.common.Shell;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.NonNull;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream;
import org.apache.commons.io.file.PathUtils;
import org.apache.commons.lang3.StringUtils;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import java.io.IOException;
import java.io.OutputStream;
import java.io.Serial;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Semaphore;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.lang.model.SourceVersion;
import static com.flowlogix.starter.common.StarterParameters.ARCHETYPE_VERSION;
import static com.flowlogix.starter.common.StarterParameters.ARTIFACT_ID;
import static com.flowlogix.starter.common.StarterParameters.DEFAULT_ARTIFACT;
import static com.flowlogix.starter.common.StarterParameters.DEFAULT_GROUP;
import static com.flowlogix.starter.common.StarterParameters.DEFAULTS;
import static com.flowlogix.starter.common.StarterParameters.GROUP_ID;
import static com.flowlogix.starter.common.StarterParameters.LATEST;
import static com.flowlogix.starter.common.StarterParameters.PACKAGE;
import static com.flowlogix.starter.common.StarterParameters.defaultValue;
import static com.flowlogix.util.Streams.readString;
import static java.util.function.Predicate.not;

@Slf4j
@ApplicationScoped
public class ArchetypeGenerator {
    private static final Pattern PACKAGE_SEPARATOR = Pattern.compile("\\.");
    /// Characters, and the empty place before a leading digit, that need an underscore in a package name
    private static final Pattern INVALID_IN_PACKAGE = Pattern.compile("[^a-z0-9_]|^(?=[0-9])");
    @Inject
    @ConfigProperty(name = "com.flowlogix.starter.generator-threads", defaultValue = "4")
    int generatorThreads;
    @Inject
    @ConfigProperty(name = "com.flowlogix.starter.jvm-options", defaultValue = "-Xmx256m")
    String jvmOptions;
    private Semaphore semaphore;

    public record Parameter(@NonNull String key, String value) { }

    /// A generated project, deleted when closed
    public record Project(Path directory) implements AutoCloseable {
        @Override
        @SneakyThrows(IOException.class)
        public void close() {
            PathUtils.deleteDirectory(directory);
        }
    }

    /// Maven could not generate the project; the message is its output, for the user
    public static class GenerationException extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        GenerationException(String output) {
            // an expected failure, whose stack trace says nothing
            super(output, null, false, false);
        }
    }

    @PostConstruct
    void init() {
        semaphore = new Semaphore(generatorThreads);
    }

    @SneakyThrows({IOException.class, InterruptedException.class})
    public Project generateArchetype(ArchetypeMetadata archetype, List<Parameter> inputParameters) {
        semaphore.acquire();
        try {
            var project = new Project(createProjectDirectory());
            try {
                runMaven(archetype, inputParameters, project.directory());
                return project;
            } catch (IOException | InterruptedException | RuntimeException e) {
                project.close();
                throw e;
            }
        } finally {
            semaphore.release();
        }
    }

    private void runMaven(ArchetypeMetadata archetype, List<Parameter> inputParameters, Path directory)
            throws IOException, InterruptedException {
        // configures only this Maven run, and is not part of the project
        Path mavenConfig = Files.createDirectory(directory.resolve(".mvn"));
        Files.writeString(mavenConfig.resolve("jvm.config"), jvmOptions + System.lineSeparator());
        var builder = new ProcessBuilder(generateMavenCommandLine(archetype, inputParameters, directory.toString()))
                .directory(directory.toFile());
        String userHome = System.getProperty("user.home");
        Path javaVersionFile = Path.of(userHome, "var",
                System.getProperty("com.flowlogix.starter.java-version-file", "java-25-version"));
        if (Files.exists(javaVersionFile)) {
            builder.environment().put("JAVA_HOME", "%s/.sdkman/candidates/java/%s"
                    .formatted(userHome, Files.readString(javaVersionFile).strip()));
        }
        Process maven;
        try {
            maven = builder.start();
        } catch (IllegalStateException e) {
            // the application is being redeployed, which is not worth a warning
            throw new CancellationException(e.getMessage());
        }
        // read before waiting, so that Maven does not block on a full pipe
        String output = readString(maven.getInputStream());
        if (maven.waitFor() != 0) {
            throw new GenerationException(output);
        }
        PathUtils.deleteDirectory(mavenConfig);
    }

    public static List<String> generateMavenCommandLine(ArchetypeMetadata archetype, List<Parameter> inputParameters,
                                                        String projectDirectory) {
        return Stream.concat(Stream.of("mvn", "archetype:generate"),
                extractParameters(archetype, inputParameters, projectDirectory).entrySet().stream()
                        .map(entry -> "-D%s=%s".formatted(entry.getKey(), entry.getValue()))).toList();
    }

    public static String mavenCommand(ArchetypeMetadata archetype, List<Parameter> inputParameters, Shell shell) {
        return Stream.concat(Stream.of("mvn", "archetype:generate"),
                extractParameters(archetype, inputParameters, null).entrySet().stream()
                        .map(entry -> shell.quotedOption("-D" + entry.getKey(), entry.getValue())))
                .collect(Collectors.joining(" "));
    }

    /// The parameters without those left at their defaults, so that requests for the same project are equal
    static Map<String, String> customized(ArchetypeMetadata archetype, List<Parameter> inputParameters) {
        var parameters = new TreeMap<>(extractParameters(archetype, inputParameters, null));
        // a new release of the archetype must not be served projects generated from the previous one
        resolveLatest(archetype, parameters);
        var defaults = defaults(archetype);
        archetype.properties().forEach(property -> parameters.remove(property.key(), defaults.get(property.key())));
        return Map.copyOf(parameters);
    }

    public static Map<String, String> defaults(ArchetypeMetadata archetype) {
        var defaults = new TreeMap<String, String>();
        archetype.properties().stream().filter(property -> defaultValue(property) != null)
                .forEach(property -> defaults.put(property.key(), defaultValue(property)));
        defaults.putAll(defaultOverrides(archetype));
        return defaults;
    }

    /// The generator's own defaults and the server's, which replace the archetype's
    private static Map<String, String> defaultOverrides(ArchetypeMetadata archetype) {
        var defaults = new TreeMap<>(DEFAULTS);
        defaults.putAll(archetype.overrides());
        return defaults;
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
        parameters.put(GROUP_ID, DEFAULT_GROUP);
        parameters.put(ARTIFACT_ID, DEFAULT_ARTIFACT);
        // same defaults as the web page, so a bare request and the page produce the same project
        parameters.putAll(defaultOverrides(archetype));

        for (Parameter parameter : inputParameters) {
            if (StringUtils.isNotBlank(parameter.value())) {
                parameters.put(parameter.key(), parameter.value().trim());
            }
        }
        parameters.putIfAbsent(PACKAGE, defaultPackage(parameters.get(GROUP_ID), parameters.get(ARTIFACT_ID)));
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

    /// Group and artifact as a valid Java package name
    private static String defaultPackage(String group, String artifact) {
        return PACKAGE_SEPARATOR.splitAsStream("%s.%s".formatted(group, artifact).toLowerCase(Locale.ROOT))
                .filter(not(String::isEmpty))
                .map(name -> INVALID_IN_PACKAGE.matcher(name).replaceAll("_"))
                .map(name -> SourceVersion.isName(name) ? name : name + "_")
                .collect(Collectors.joining("."));
    }

    private static Path createProjectDirectory() throws IOException {
        return Files.createTempDirectory("starter-generator-project-",
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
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
        ZipArchiveEntry zipEntry = new ZipArchiveEntry(isDirectory ? relativizedPath + "/" : relativizedPath);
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
