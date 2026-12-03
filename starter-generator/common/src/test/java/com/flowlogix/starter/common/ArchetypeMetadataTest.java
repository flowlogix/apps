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
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class ArchetypeMetadataTest {
    @Test
    void readsKeysDefaultsAndValidationPatterns() {
        assertThat(ArchetypeMetadata.bundled().properties())
                .contains(new Property("useShiro", "false", null))
                .anySatisfy(property -> {
                    assertThat(property.key()).isEqualTo("baseType");
                    assertThat("glassfish").matches(property.validationRegex());
                    assertThat("foo").doesNotMatch(property.validationRegex());
                });
    }
}
