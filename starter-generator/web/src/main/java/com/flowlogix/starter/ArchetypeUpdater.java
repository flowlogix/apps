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
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;
import lombok.Getter;
import lombok.Synchronized;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.rest.client.inject.RegisterRestClient;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import org.slf4j.event.Level;
import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.zip.ZipInputStream;
import static java.util.function.Predicate.not;

/**
 * The starter archetype in use, which follows new releases so that they take effect without a new build
 * of the generator. It starts as the one this build depends on.
 *
 * <p>It reads the release version from the repository's {@code maven-metadata.xml}, and when it changes,
 * the properties from that release's jar. Generation uses that version rather than LATEST,
 * so the defaults offered and the project generated always come from the same archetype.
 */
@Slf4j
@ApplicationScoped
public class ArchetypeUpdater {
    @Inject
    @RestClient
    MavenRepository mavenCentral;
    @Inject
    @ConfigProperty(name = "com.flowlogix.starter.archetype-updates-enabled", defaultValue = "true")
    boolean enabled;
    /// Replaces the archetype's default, for example with {@code -DshiroVersion=...}
    @Inject
    @ConfigProperty(name = "shiroVersion")
    Optional<String> shiroVersion = Optional.empty();
    /// Replaces the archetype's default, for example with {@code -DarqDroneVersion=...}
    @Inject
    @ConfigProperty(name = "arqDroneVersion")
    Optional<String> arqDroneVersion = Optional.empty();
    /// Replaces the archetype's default, for example with {@code -DarqGrapheneVersion=...}
    @Inject
    @ConfigProperty(name = "arqGrapheneVersion")
    Optional<String> arqGrapheneVersion = Optional.empty();
    /// The archetype in use, with the server's defaults
    @Getter
    private volatile ArchetypeMetadata archetype = ArchetypeMetadata.bundled();

    @PostConstruct
    void init() {
        archetype = withServerDefaults(ArchetypeMetadata.bundled());
    }

    /**
     * The starter archetype in a Maven repository, Maven Central unless
     * {@code com.flowlogix.starter.archetype-repository/mp-rest/url} says otherwise.
     */
    @Path("com/flowlogix/archetypes/starter")
    @RegisterRestClient(configKey = "com.flowlogix.starter.archetype-repository",
            baseUri = "https://repo.maven.apache.org/maven2/")
    interface MavenRepository {
        /** The archetype's {@code maven-metadata.xml}, which names its latest release. */
        @GET
        @Path("maven-metadata.xml")
        InputStream metadata();

        /** A file of a release, such as its jar. */
        // the jar's name repeats the version, which a REST client path cannot do with one variable
        @GET
        @Path("{version}/{file}")
        InputStream file(@PathParam("version") String version, @PathParam("file") String file);
    }

    /**
     * Loads the latest release of the archetype if it is not the one in use.
     * A failure leaves the one in use, and is only logged.
     */
    @Synchronized
    public void update() {
        if (!enabled) {
            return;
        }
        try {
            String release = releaseVersion();
            if (!release.equals(archetype.version())) {
                archetype = load(release);
                log.debug("Starter archetype updated to version {}", release);
            }
        } catch (Exception e) {
            // including what ArchetypeMetadata throws sneakily
            // a repository that asks to slow down gets it anyway with the next hourly check
            log.atLevel(e instanceof WebApplicationException failure
                    && failure.getResponse().getStatus() == Response.Status.TOO_MANY_REQUESTS.getStatusCode()
                    ? Level.DEBUG : Level.WARN)
                    .log("Could not check for a new starter archetype, staying with version {}: {}",
                            archetype.version(), e.toString());
        }
    }

    String releaseVersion() throws IOException {
        try (var metadata = mavenCentral.metadata()) {
            return ArchetypeMetadata.releaseVersion(metadata);
        }
    }

    ArchetypeMetadata load(String release) throws IOException {
        try (var jar = new ZipInputStream(mavenCentral.file(release, "starter-%s.jar".formatted(release)))) {
            return withServerDefaults(ArchetypeMetadata.read(release, descriptor(jar, release)));
        }
    }

    /// Only for the properties this version of the archetype declares, others would be passed to it for nothing
    ArchetypeMetadata withServerDefaults(ArchetypeMetadata metadata) {
        var overrides = new TreeMap<String, String>();
        Map.of("shiroVersion", shiroVersion, "arqDroneVersion", arqDroneVersion,
                "arqGrapheneVersion", arqGrapheneVersion).forEach((property, version) -> version
                .map(String::strip).filter(not(String::isBlank))
                .filter(value -> metadata.property(property).isPresent())
                .ifPresent(value -> overrides.put(property, value)));
        return metadata.withOverrides(Map.copyOf(overrides));
    }

    /// The release's jar, positioned at the archetype's descriptor
    private static InputStream descriptor(ZipInputStream jar, String version) throws IOException {
        for (var entry = jar.getNextEntry(); entry != null; entry = jar.getNextEntry()) {
            if (ArchetypeMetadata.DESCRIPTOR.equals(entry.getName())) {
                return jar;
            }
        }
        throw new IOException("No %s in starter %s".formatted(ArchetypeMetadata.DESCRIPTOR, version));
    }
}
