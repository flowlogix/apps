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
import com.flowlogix.starter.api.StarterResource;
import com.flowlogix.starter.common.DownloadRequest.ParameterDescriptor;
import com.flowlogix.starter.common.StarterParameters;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import java.util.List;
import java.util.stream.Collectors;
import static org.assertj.core.api.Assertions.assertThat;

@Isolated
class ArchetypeGeneratorTest {
    private final String originalShiroVersion = System.getProperty("shiroVersion");

    @AfterEach
    void restoreShiroVersion() {
        if (originalShiroVersion == null) {
            System.clearProperty("shiroVersion");
        } else {
            System.setProperty("shiroVersion", originalShiroVersion);
        }
    }

    @Test
    void serverShiroDefaultIsSharedByMetadataGenerationAndCacheKeys() {
        System.setProperty("shiroVersion", " server-shiro ");
        var defaults = new StarterResource().parameters().stream()
                .filter(parameter -> parameter.defaultValue() != null)
                .collect(Collectors.toMap(ParameterDescriptor::key, ParameterDescriptor::defaultValue));

        assertThat(new StarterResource().parameters())
                .anySatisfy(parameter -> assertThat(parameter).extracting("key", "flag").containsExactly("useShiro", true))
                .anySatisfy(parameter -> assertThat(parameter).extracting("key", "flag").containsExactly("baseType", false));
        assertThat(defaults).containsEntry("shiroVersion", "server-shiro")
                .containsEntry(StarterParameters.PACKAGING_TYPE,
                        StarterParameters.defaultValue(StarterParameters.PACKAGING_TYPE));
        assertThat(ArchetypeGenerator.generateMavenCommandLine(List.of(), null))
                .contains("-DshiroVersion=\"server-shiro\"");
        var explicit = List.of(new Parameter("shiroVersion", "custom-shiro"));
        assertThat(ArchetypeGenerator.generateMavenCommandLine(explicit, null))
                .contains("-DshiroVersion=\"custom-shiro\"").doesNotContain("-DshiroVersion=\"server-shiro\"");
        assertThat(ArchetypeGenerator.cacheKey(List.of()))
                .isEqualTo(ArchetypeGenerator.cacheKey(List.of(
                        new Parameter("shiroVersion", "server-shiro"))))
                .isNotEqualTo(ArchetypeGenerator.cacheKey(explicit));
    }

    @Test
    void blankShiroOverrideLeavesArchetypeDefaultUnspecified() {
        System.setProperty("shiroVersion", " ");

        assertThat(ArchetypeGenerator.defaults().get("shiroVersion"))
                .isEqualTo(StarterParameters.defaultValue("shiroVersion"));
        assertThat(ArchetypeGenerator.generateMavenCommandLine(List.of(), null))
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

        assertThat(ArchetypeGenerator.generateMavenCommandLine(parameters, null))
                .contains("-Dpackage=\"%s\"".formatted(expected));
    }

    @Test
    void defaultsShareKeysAndDifferentOptionsDoNot() {
        assertThat(ArchetypeGenerator.cacheKey(List.of()))
                .isEqualTo(ArchetypeGenerator.cacheKey(List.of(
                        new Parameter("artifactId", "starter"), new Parameter("version", " "),
                        new Parameter("groupId", "com.example"), new Parameter("baseType", "payara"))))
                .isEqualTo(ArchetypeGenerator.cacheKey(List.of(
                        new Parameter("useMavenCache", "true"), new Parameter("useCodeCoverage", "true"),
                        new Parameter("useArquillianGraphene", "true"))))
                .isNotEqualTo(ArchetypeGenerator.cacheKey(List.of(new Parameter("useMavenCache", "false"))))
                .isNotEqualTo(ArchetypeGenerator.cacheKey(List.of(new Parameter("useShiro", "false"))))
                .isNotEqualTo(ArchetypeGenerator.cacheKey(List.of(new Parameter("archetypeVersion", "154"))));
    }
}
