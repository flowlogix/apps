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
import com.flowlogix.starter.common.StarterParameters;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;

class ArchetypeGeneratorTest {
    private static final ArchetypeMetadata BUNDLED = ArchetypeMetadata.bundled();

    @Test
    void runsTheArchetypeInUseButShowsLatest() {
        var archetype = new ArchetypeMetadata("9999", BUNDLED.properties());
        var latest = List.of(new Parameter(StarterParameters.ARCHETYPE_VERSION, "LATEST"));
        var explicit = List.of(new Parameter(StarterParameters.ARCHETYPE_VERSION, "154"));

        assertThat(ArchetypeGenerator.generateMavenCommandLine(archetype, List.of(), null))
                .as("a saved command stays current").contains("-DarchetypeVersion=\"LATEST\"");
        assertThat(ArchetypeGenerator.generateMavenCommandLine(archetype, List.of(), "/project"))
                .isEqualTo(ArchetypeGenerator.generateMavenCommandLine(archetype, latest, "/project"))
                .contains("-DarchetypeVersion=9999");
        assertThat(ArchetypeGenerator.generateMavenCommandLine(archetype, explicit, "/project"))
                .contains("-DarchetypeVersion=154");
        assertThat(ArchetypeGenerator.cacheKey(archetype, List.of())).contains("archetypeVersion=9999")
                .isEqualTo(ArchetypeGenerator.cacheKey(archetype, latest));
    }

    @Test
    void serverShiroDefaultIsSharedByMetadataGenerationAndCacheKeys() {
        var archetype = BUNDLED.withOverrides(Map.of("shiroVersion", "server-shiro"));
        assertThat(ArchetypeGenerator.defaults(archetype)).containsEntry("shiroVersion", "server-shiro")
                .containsEntry(StarterParameters.PACKAGING_TYPE,
                        StarterParameters.defaultValue(archetype, StarterParameters.PACKAGING_TYPE));
        assertThat(ArchetypeGenerator.generateMavenCommandLine(archetype, List.of(), null))
                .contains("-DshiroVersion=\"server-shiro\"");
        var explicit = List.of(new Parameter("shiroVersion", "custom-shiro"));
        assertThat(ArchetypeGenerator.generateMavenCommandLine(archetype, explicit, null))
                .contains("-DshiroVersion=\"custom-shiro\"").doesNotContain("-DshiroVersion=\"server-shiro\"");
        assertThat(ArchetypeGenerator.cacheKey(archetype, List.of()))
                .isEqualTo(ArchetypeGenerator.cacheKey(archetype, List.of(
                        new Parameter("shiroVersion", "server-shiro"))))
                .isNotEqualTo(ArchetypeGenerator.cacheKey(archetype, explicit));
    }

    @Test
    void withoutOverrideShiroIsLeftToTheArchetype() {
        assertThat(ArchetypeGenerator.generateMavenCommandLine(BUNDLED, List.of(), null))
                .noneMatch(argument -> argument.startsWith("-DshiroVersion="));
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

        assertThat(ArchetypeGenerator.generateMavenCommandLine(BUNDLED, parameters, null))
                .contains("-Dpackage=\"%s\"".formatted(expected));
    }

    @Test
    void defaultsShareKeysAndDifferentOptionsDoNot() {
        assertThat(ArchetypeGenerator.cacheKey(BUNDLED, List.of()))
                .isEqualTo(ArchetypeGenerator.cacheKey(BUNDLED, List.of(
                        new Parameter("artifactId", "starter"), new Parameter("version", " "),
                        new Parameter("groupId", "com.example"), new Parameter("baseType", "payara"))))
                .isEqualTo(ArchetypeGenerator.cacheKey(BUNDLED, List.of(
                        new Parameter("useMavenCache", "true"), new Parameter("useCodeCoverage", "true"),
                        new Parameter("useArquillianGraphene", "true"))))
                .isNotEqualTo(ArchetypeGenerator.cacheKey(BUNDLED, List.of(new Parameter("useMavenCache", "false"))))
                .isNotEqualTo(ArchetypeGenerator.cacheKey(BUNDLED, List.of(new Parameter("useShiro", "false"))))
                .isNotEqualTo(ArchetypeGenerator.cacheKey(BUNDLED, List.of(new Parameter("archetypeVersion", "154"))));
    }
}
