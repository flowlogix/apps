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
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;

/// Unit tests of the code shared by the web generator and the CLI
class StarterCommonTest {
    /// Values in pasted commands are not expanded by the shell
    @Nested
    class ShellQuoting {
        @ParameterizedTest
        @CsvSource(quoteCharacter = '|', value = {
                "POSIX, Bob's App, \"Bob's App\"",
                "POSIX, Say \"Hi\", 'Say \"Hi\"'",
                "POSIX, Bob's $HOME, 'Bob'\\''s $HOME'",
                "POWERSHELL, Bob's $HOME, 'Bob''s $HOME'"
        })
        void quotedValuesAreNotExpanded(Shell shell, String value, String quoted) {
            assertEquals(quoted, shell.quote(value));
        }
    }

    /// Parameters go into the path, where a '+' would not mean a space
    @Nested
    class DownloadUrl {
        @Test
        void parametersAreMatrixParametersOfTheEndpoint() {
            assertEquals("https://example.com/generate/;projectName=My%20Project",
                    DownloadRequest.url("https://example.com/generate/", Map.of("projectName", "My Project")));
            assertEquals("https://example.com/generate", DownloadRequest.url("https://example.com/generate/", Map.of()));
        }
    }

    /// The archetype's own descriptor is read
    @Nested
    class Metadata {
        @Test
        void readsPropertiesWithTheirDefaultsAndPatterns() {
            var descriptor = """
                    <archetype-descriptor><requiredProperties>
                        <requiredProperty key="baseType"><validationRegex>a|b</validationRegex></requiredProperty>
                        <requiredProperty key="useShiro"><defaultValue>false</defaultValue></requiredProperty>
                    </requiredProperties></archetype-descriptor>
                    """;
            assertThat(ArchetypeMetadata.read("1", new ByteArrayInputStream(descriptor.getBytes(StandardCharsets.UTF_8))))
                    .isEqualTo(new ArchetypeMetadata("1", List.of(new Property("baseType", null, "a|b"),
                            new Property("useShiro", "false", null))));
        }
    }
}
