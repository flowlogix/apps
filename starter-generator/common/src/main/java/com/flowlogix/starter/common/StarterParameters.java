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
package com.flowlogix.starter.common;

import com.flowlogix.starter.common.ArchetypeMetadata.Property;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import java.util.List;
import java.util.Map;

/**
 * Names the generator's download endpoint gives to parameters that are not properties of the archetype.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
@SuppressWarnings({"checkstyle:JavadocVariable", "HideUtilityClassConstructor"})
public class StarterParameters {
    public static final String GROUP = "group";
    public static final String ARTIFACT = "artifact";
    public static final String PACKAGE = "package";
    public static final String ARCHETYPE_VERSION = "archetypeVersion";
    public static final String PACKAGING_TYPE = "packagingType";
    public static final String BASE_TYPE = "baseType";
    public static final String PROJECT_NAME = "projectName";
    public static final String VERSION = "version";
    public static final String GROUP_ID = "groupId";
    public static final String ARTIFACT_ID = "artifactId";
    /** Archetype version that stands for the latest release. */
    public static final String LATEST = "LATEST";
    /** Packaging types offered by name. */
    public static final List<String> PACKAGING_TYPES = List.of("jar", "war", "ear");
    /** Group the generator uses when none is given. */
    public static final String DEFAULT_GROUP = "com.example";
    /** Artifact the generator uses when none is given. */
    public static final String DEFAULT_ARTIFACT = "starter";
    /**
     * Values the generator uses for parameters that are left out, where it does not follow the archetype's own
     * defaults. They are the web page's initial choices too, so the page, the CLI and a bare request agree.
     */
    public static final Map<String, String> DEFAULTS = Map.of(
            PROJECT_NAME, "Starter Project",
            BASE_TYPE, "payara",
            PACKAGING_TYPE, "war",
            "useShiro", "true",
            "useAgenticAI", "true",
            "useOmniFaces", "true",
            "usePrimeFaces", "true",
            "useLazyModel", "true");

    // --version prints the version of the command line itself
    private static final Map<String, String> RENAMED_OPTIONS = Map.of(VERSION, "projectVersion");

    /**
     * Name of the JStarter command line option that sets a parameter.
     */
    public static String optionName(String parameter) {
        return RENAMED_OPTIONS.getOrDefault(parameter, parameter);
    }

    /**
     * The value the generator uses for a property that is left out: its own default, or else the archetype's.
     */
    public static String defaultValue(Property property) {
        return DEFAULTS.getOrDefault(property.key(), property.defaultValue());
    }

    /**
     * The value the generator uses for a property of an archetype that is left out, by its name:
     * the archetype's override, its own default, or else the archetype's.
     */
    public static String defaultValue(ArchetypeMetadata archetype, String property) {
        return archetype.overrides().getOrDefault(property, archetype.property(property)
                .map(StarterParameters::defaultValue).orElseGet(() -> DEFAULTS.get(property)));
    }
}
