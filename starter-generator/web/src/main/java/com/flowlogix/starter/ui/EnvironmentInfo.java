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
package com.flowlogix.starter.ui;

import static java.util.Objects.requireNonNullElseGet;
import static java.util.function.Predicate.not;
import static java.util.stream.Collectors.joining;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Named;
import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;
import java.util.stream.Stream;
import lombok.Cleanup;
import lombok.Getter;
import lombok.SneakyThrows;

/**
 * Build version and commit from {@code git.properties}, written by the git-commit-id plugin.
 * Versions resource URLs via OmniFaces, so each deployment busts the browser cache.
 */
@Named
@ApplicationScoped
public class EnvironmentInfo {
    /**
     * Project version without {@code -SNAPSHOT}, and commit, such as {@code 1.x-9c8b0fb}.
     * Blank when built outside of git, which turns resource versioning off.
     */
    @Getter
    private final String version;

    @SneakyThrows(IOException.class)
    public EnvironmentInfo() {
        @Cleanup var stream = requireNonNullElseGet(getClass().getResourceAsStream("/git.properties"),
                InputStream::nullInputStream);
        var props = new Properties();
        props.load(stream);
        version = Stream.of(props.getProperty("git.build.version", "").replace("-SNAPSHOT", ""),
                props.getProperty("git.commit.id.abbrev", "")).filter(not(String::isEmpty)).collect(joining("-"));
    }
}
