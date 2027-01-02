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

import com.flowlogix.starter.ArchetypeCache.WarmupBudget;
import com.flowlogix.starter.ArchetypeGenerator.GenerationException;
import com.flowlogix.starter.ArchetypeGenerator.Parameter;
import com.flowlogix.starter.ArchetypeGenerator.Project;
import com.flowlogix.starter.ArchetypeUpdater.MavenRepository;
import com.flowlogix.starter.common.ArchetypeMetadata;
import com.flowlogix.starter.common.ArchetypeMetadata.Property;
import com.flowlogix.starter.common.Shell;
import com.flowlogix.starter.common.StarterParameters;
import jakarta.enterprise.concurrent.ManagedExecutorService;
import jakarta.ws.rs.ProcessingException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.JarURLConnection;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/// Unit tests of generating, caching and updating the archetype
class ArchetypeTest {
    /// Maven command lines, defaults and cache keys
    @Nested
    class Generator {
        private static final ArchetypeMetadata BUNDLED = ArchetypeMetadata.bundled();

        @Test
        void runsTheArchetypeInUseButShowsLatest() {
            var archetype = new ArchetypeMetadata("9999", BUNDLED.properties());
            var latest = List.of(new Parameter(StarterParameters.ARCHETYPE_VERSION, "LATEST"));
            var explicit = List.of(new Parameter(StarterParameters.ARCHETYPE_VERSION, "154"));

            assertThat(ArchetypeGenerator.mavenCommand(archetype, List.of(), Shell.POSIX))
                    .as("a saved command stays current").contains("-DarchetypeVersion=\"LATEST\"");
            assertThat(ArchetypeGenerator.generateMavenCommandLine(archetype, List.of(), "/project"))
                    .isEqualTo(ArchetypeGenerator.generateMavenCommandLine(archetype, latest, "/project"))
                    .contains("-DarchetypeVersion=9999");
            assertThat(ArchetypeGenerator.generateMavenCommandLine(archetype, explicit, "/project"))
                    .contains("-DarchetypeVersion=154");
            assertThat(ArchetypeGenerator.customized(archetype, List.of()))
                    .containsEntry(StarterParameters.ARCHETYPE_VERSION, "9999")
                    .isEqualTo(ArchetypeGenerator.customized(archetype, latest));
        }

        @Test
        void serverShiroDefaultIsSharedByMetadataGenerationAndCacheKeys() {
            var archetype = BUNDLED.withOverrides(Map.of("shiroVersion", "server-shiro"));
            assertThat(ArchetypeGenerator.defaults(archetype)).containsEntry("shiroVersion", "server-shiro");
            assertThat(ArchetypeGenerator.mavenCommand(archetype, List.of(), Shell.POSIX))
                    .contains("-DshiroVersion=\"server-shiro\"");
            var explicit = List.of(new Parameter("shiroVersion", "custom-shiro"));
            assertThat(ArchetypeGenerator.mavenCommand(archetype, explicit, Shell.POSIX))
                    .contains("-DshiroVersion=\"custom-shiro\"").doesNotContain("-DshiroVersion=\"server-shiro\"");
            assertThat(ArchetypeGenerator.customized(archetype, List.of()))
                    .isEqualTo(ArchetypeGenerator.customized(archetype, List.of(
                            new Parameter("shiroVersion", "server-shiro"))))
                    .isNotEqualTo(ArchetypeGenerator.customized(archetype, explicit));
        }

        @Test
        void withoutOverrideShiroIsLeftToTheArchetype() {
            assertThat(ArchetypeGenerator.mavenCommand(BUNDLED, List.of(), Shell.POSIX)).doesNotContain("-DshiroVersion=");
        }

        @ParameterizedTest
        @CsvSource({
                ",, com.example.starter",
                "com.acme,, com.acme.starter",
                ", orders, com.example.orders",
                "com.Acme, My-App, com.acme.my_app",
                "com.my-org, 2048, com.my_org._2048",
                "com.acme, new, com.acme.new_"
        })
        void packageDefaultsToTheGroupAndArtifact(String group, String artifact, String expected) {
            var parameters = List.of(new Parameter("groupId", group), new Parameter("artifactId", artifact));

            assertThat(ArchetypeGenerator.mavenCommand(BUNDLED, parameters, Shell.POSIX))
                    .contains("-Dpackage=\"%s\"".formatted(expected));
        }

        @Test
        void defaultsShareKeysAndDifferentOptionsDoNot() {
            var archetype = new ArchetypeMetadata("1", List.of(new Property("flag", "true", null)));
            assertThat(ArchetypeGenerator.customized(archetype, List.of()))
                    .isEqualTo(ArchetypeGenerator.customized(archetype, List.of(
                            new Parameter("artifactId", "starter"), new Parameter("version", " "),
                            new Parameter("groupId", "com.example"), new Parameter("flag", "true"))))
                    .isNotEqualTo(ArchetypeGenerator.customized(archetype, List.of(new Parameter("flag", "false"))))
                    .isNotEqualTo(ArchetypeGenerator.customized(archetype, List.of(new Parameter("archetypeVersion", "154"))));
        }
    }

    /// Pinned projects and the warmup budget
    @Nested
    class Cache {
        private static final Duration LIFETIME = Duration.ofHours(4);
        private static final int MAX_ENTRIES = 10;
        private static final int WARMUP_BUDGET = 5;
        /// war, jar and quarkus
        private static final int PINNED_PROJECTS = 3;
        @TempDir
        Path projects;
        private final AtomicLong now = new AtomicLong();
        private final ArchetypeCache cache = new ArchetypeCache(now::get);
        private int generated;

        @BeforeEach
        void setup() {
            cache.hours = LIFETIME.toHours();
            cache.maxEntries = MAX_ENTRIES;
            cache.warmupEnabled = true;
            cache.updater = new ArchetypeUpdater();
            cache.generator = mock(ArchetypeGenerator.class);
            cache.executor = mock(ManagedExecutorService.class);
            doAnswer(invocation -> {
                invocation.<Runnable>getArgument(0).run();
                return null;
            }).when(cache.executor).execute(any());
            when(cache.generator.generateArchetype(any(), any())).thenAnswer(_ -> project("generated"));
            cache.init();
        }

        @AfterEach
        void close() {
            cache.close();
        }

        @Test
        void oldDefaultsAreRefreshedAndKeptWhenTheRefreshFails() {
            cache.warmDefaults();
            verify(cache.generator, times(PINNED_PROJECTS)).generateArchetype(any(), any());
            now.set(LIFETIME.toNanos());
            when(cache.generator.generateArchetype(any(), any())).thenThrow(new GenerationException("refresh failed"));
            cache.warmDefaults();
            cache.download(List.of()).close();
            verify(cache.generator, times(2 * PINNED_PROJECTS)).generateArchetype(any(), any());
        }

        @Test
        void warmupBudgetPausesForAMinute() {
            var budget = new WarmupBudget();
            IntStream.range(0, WARMUP_BUDGET).forEach(_ -> assertThat(budget.acquire(0)).isTrue());
            assertThat(budget.acquire(0)).isFalse();
            assertThat(budget.acquire(Duration.ofMinutes(1).toNanos())).isTrue();
        }

        private Project project(String pom) throws IOException {
            Path directory = Files.createDirectory(projects.resolve("project-" + generated++));
            Files.writeString(directory.resolve("pom.xml"), pom);
            return new Project(directory);
        }
    }

    /// Following new releases of the archetype
    @Nested
    @ExtendWith(MockitoExtension.class)
    class Updater {
        @Mock
        MavenRepository mavenCentral;
        @InjectMocks
        ArchetypeUpdater updater;

        @BeforeEach
        void enable() {
            updater.enabled = true;
        }

        @Test
        void newReleaseIsLoadedOnce() throws IOException {
            when(mavenCentral.metadata()).then(_ -> metadata("9999"));
            when(mavenCentral.file("9999", "starter-9999.jar")).thenReturn(bundledJar());

            updater.update();
            assertThat(updater.getArchetype())
                    .isEqualTo(new ArchetypeMetadata("9999", ArchetypeMetadata.bundled().properties()));

            updater.update();
            verify(mavenCentral).file(any(), any());
        }

        @Test
        void unreachableRepositoryKeepsCurrentArchetype() {
            when(mavenCentral.metadata()).thenThrow(new ProcessingException("unreachable"));

            updater.update();
            assertThat(updater.getArchetype()).isSameAs(ArchetypeMetadata.bundled());
            verify(mavenCentral, never()).file(any(), any());
        }

        @Test
        void serverShiroVersionReplacesTheArchetypeDefaultUnlessBlank() {
            updater.shiroVersion = Optional.of(" server-shiro ");
            updater.init();
            assertThat(updater.getArchetype().overrides()).containsExactly(entry("shiroVersion", "server-shiro"));

            updater.shiroVersion = Optional.of(" ");
            updater.init();
            assertThat(updater.getArchetype().overrides()).isEmpty();
        }

        @Test
        void serverVersionIsLeftOutWhenTheArchetypeDoesNotDeclareIt() {
            updater.shiroVersion = Optional.of("server-shiro");
            assertThat(updater.withServerDefaults(new ArchetypeMetadata("1", List.of())).overrides()).isEmpty();
        }

        private static InputStream metadata(String release) {
            return new ByteArrayInputStream("<metadata><versioning><release>%s</release></versioning></metadata>"
                    .formatted(release).getBytes(StandardCharsets.UTF_8));
        }

        /// The jar of the archetype this build depends on, as a repository would serve it
        private InputStream bundledJar() throws IOException {
            var descriptor = getClass().getClassLoader().getResource(ArchetypeMetadata.DESCRIPTOR);
            return ((JarURLConnection) descriptor.openConnection()).getJarFileURL().openStream();
        }
    }
}
