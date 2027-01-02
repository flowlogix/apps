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

import com.flowlogix.starter.ArchetypeGenerator.Parameter;
import com.flowlogix.starter.common.ArchetypeMetadata;
import com.github.benmanes.caffeine.cache.AsyncLoadingCache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import com.github.benmanes.caffeine.cache.Ticker;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.annotation.Resource;
import jakarta.enterprise.concurrent.ManagedExecutorService;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;
import lombok.Synchronized;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.io.file.PathUtils;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.Serial;
import java.io.Serializable;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

import static com.flowlogix.starter.common.StarterParameters.BASE_TYPE;
import static com.flowlogix.starter.common.StarterParameters.PACKAGING_TYPE;
import static java.util.function.Predicate.not;

/**
 * Generated projects as ZIP files, so that the same choices are generated once, and Maven does not run
 * while a user waits for the most common ones.
 */
@Slf4j
@ApplicationScoped
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class ArchetypeCache {
    /** Projects generated at startup, and whenever the archetype is updated, and kept warm. */
    private static final List<List<Parameter>> PINNED = List.of(
            List.of(new Parameter(PACKAGING_TYPE, "war")),
            List.of(new Parameter(PACKAGING_TYPE, "jar")),
            List.of(new Parameter(BASE_TYPE, "quarkus")));
    @Inject
    ArchetypeGenerator generator;
    @Inject
    ArchetypeUpdater updater;
    @Inject
    @ConfigProperty(name = "com.flowlogix.starter.cache-hours", defaultValue = "4")
    long hours;
    @Inject
    @ConfigProperty(name = "com.flowlogix.starter.cache-max-entries", defaultValue = "1000")
    int maxEntries;
    @Inject
    @ConfigProperty(name = "com.flowlogix.starter.cache-warmup-enabled", defaultValue = "true")
    boolean warmupEnabled;
    @Resource
    ManagedExecutorService executor;
    Path cacheDirectory;

    @Getter
    @Inject
    @ConfigProperty(name = "com.flowlogix.starter.cache-warmup-delay-ms", defaultValue = "2000")
    private int cacheWarmupDelay;
    private final Ticker ticker;
    private AsyncLoadingCache<Key, Zip> zipsCache;
    /// Pinned projects being generated, one after another
    private CompletableFuture<?> warming = CompletableFuture.completedFuture(null);

    @SuppressWarnings("unused")
    public ArchetypeCache() {
        this(Ticker.systemTicker());
    }

    /// Limits how many projects a user's choices generate ahead of a download, per minute
    public static class WarmupBudget implements Serializable {
        @Serial
        private static final long serialVersionUID = 2L;
        private static final int GENERATIONS = 5;
        private static final long PAUSE = Duration.ofMinutes(1).toNanos();
        // ticker readings mean nothing in another JVM, so the budget starts over there
        private transient int generations;
        private transient long resumeAt;

        @Synchronized
        boolean acquire(long now) {
            if (generations == GENERATIONS) {
                if (now - resumeAt < 0) {
                    return false;
                }
                generations = 0;
            }
            if (++generations == GENERATIONS) {
                resumeAt = now + PAUSE;
            }
            return true;
        }
    }

    public record Download(@NonNull InputStream input) implements AutoCloseable {
        @SneakyThrows(IOException.class)
        public void write(OutputStream outputStream) {
            try (input) {
                input.transferTo(outputStream);
            }
        }

        @Override
        @SneakyThrows(IOException.class)
        public void close() {
            input.close();
        }
    }

    /// The archetype is part of the key, so that a new release is not served projects of the previous one
    record Key(ArchetypeMetadata archetype, Map<String, String> parameters) {
        static Key of(ArchetypeMetadata archetype, List<Parameter> parameters) {
            return new Key(archetype, ArchetypeGenerator.customized(archetype, parameters));
        }
    }

    private record Zip(Path path, long created) { }

    @PostConstruct
    @SneakyThrows(IOException.class)
    void init() {
        if (hours < 1 || maxEntries < 1) {
            throw new IllegalArgumentException("Cache hours and maximum entries must be positive");
        }
        cacheDirectory = Files.createTempDirectory("starter-cache-");
        log.info("Archetype ZIP cache location: {}", cacheDirectory);
        zipsCache = Caffeine.newBuilder().executor(executor).ticker(ticker).maximumSize(maxEntries)
                // pinned projects are replaced by warmDefaults, and stay until their replacement is generated
                .expireAfter(Expiry.writing((Key key, Zip _) -> isPinned(key)
                        ? Duration.ofNanos(Long.MAX_VALUE) : Duration.ofHours(hours)))
                .removalListener((_, zip, _) -> delete(zip))
                .buildAsync(this::generateZip);
    }

    @SneakyThrows(IOException.class)
    public Download download(List<Parameter> parameters) {
        var key = Key.of(updater.getArchetype(), parameters);
        try {
            return open(key);
        } catch (NoSuchFileException e) {
            // evicted between generation and opening; an open download stays readable
            zipsCache.synchronous().invalidate(key);
            return open(key);
        }
    }

    public void warm(List<Parameter> parameters, WarmupBudget budget) {
        var key = Key.of(updater.getArchetype(), parameters);
        if (warmupEnabled && zipsCache.getIfPresent(key) == null && budget.acquire(ticker.read())) {
            zipsCache.get(key);
        }
    }

    /// Generates the pinned projects of the archetype in use that are missing or old, one after another so as not
    /// to overload the server, and drops the projects of a previous archetype
    @Synchronized
    public void warmDefaults() {
        var archetype = updater.getArchetype();
        zipsCache.synchronous().asMap().keySet().removeIf(not(key -> key.archetype().equals(archetype)));
        zipsCache.synchronous().cleanUp();
        if (warmupEnabled && warming.isDone()) {
            CompletableFuture<?> previous = CompletableFuture.completedFuture(null);
            for (var parameters : PINNED) {
                previous = previous.handle((_, _) -> null).thenCompose(_ -> refreshIfOld(Key.of(archetype, parameters)));
            }
            warming = previous;
        }
    }

    @PreDestroy
    @SneakyThrows(IOException.class)
    void close() {
        zipsCache.synchronous().invalidateAll();
        PathUtils.deleteDirectory(cacheDirectory);
    }

    @SneakyThrows(IOException.class)
    private Download open(Key key) throws NoSuchFileException {
        // the synchronous view rethrows the generator's own exceptions, such as a GenerationException
        return new Download(Files.newInputStream(zipsCache.synchronous().get(key).path()));
    }

    private CompletableFuture<?> refreshIfOld(Key key) {
        var existing = zipsCache.getIfPresent(key);
        if (existing == null) {
            return zipsCache.get(key);
        }
        // a failed refresh keeps the previous project
        return existing.thenCompose(zip -> ticker.read() - zip.created() < Duration.ofHours(hours).toNanos()
                ? existing : zipsCache.synchronous().refresh(key));
    }

    private boolean isPinned(Key key) {
        return warmupEnabled && PINNED.stream().anyMatch(parameters -> Key.of(key.archetype(), parameters).equals(key));
    }

    /// Completes the future itself, so that Caffeine sees the exception rather than a CompletionException,
    /// and does not log a cancellation
    private CompletableFuture<Zip> generateZip(Key key, Executor executor) {
        var zip = new CompletableFuture<Zip>();
        executor.execute(() -> {
            try {
                zip.complete(createZip(key));
            } catch (Exception e) {
                zip.completeExceptionally(e);
            }
        });
        return zip;
    }

    private Zip createZip(Key key) throws IOException {
        var parameters = key.parameters().entrySet().stream()
                .map(parameter -> new Parameter(parameter.getKey(), parameter.getValue())).toList();
        try (var project = generator.generateArchetype(key.archetype(), parameters)) {
            Path path = Files.createTempFile(cacheDirectory, "project-", ".zip");
            try (var output = Files.newOutputStream(path)) {
                ArchetypeGenerator.createZipFile(project.directory(), output);
            } catch (IOException | RuntimeException e) {
                Files.deleteIfExists(path);
                throw e;
            }
            return new Zip(path, ticker.read());
        }
    }

    @SneakyThrows(IOException.class)
    private static void delete(Zip zip) {
        if (zip != null) {
            Files.deleteIfExists(zip.path());
        }
    }
}
