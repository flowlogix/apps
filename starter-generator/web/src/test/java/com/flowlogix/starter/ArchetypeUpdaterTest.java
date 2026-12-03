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

import com.flowlogix.starter.ArchetypeUpdater.MavenRepository;
import com.flowlogix.starter.common.ArchetypeMetadata;
import jakarta.ws.rs.ProcessingException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.JarURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ArchetypeUpdaterTest {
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

        assertThat(updater.update()).isTrue();
        assertThat(updater.getArchetype())
                .isEqualTo(new ArchetypeMetadata("9999", ArchetypeMetadata.bundled().properties()));

        assertThat(updater.update()).as("same release again").isFalse();
        verify(mavenCentral).file(any(), any());
    }

    @Test
    void unreachableRepositoryKeepsCurrentArchetype() {
        when(mavenCentral.metadata()).thenThrow(new ProcessingException("unreachable"));

        assertThat(updater.update()).isFalse();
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
