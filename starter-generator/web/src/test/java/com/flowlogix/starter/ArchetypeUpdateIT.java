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

import com.flowlogix.test.AppServerLifecycle;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The deployed generator uses the latest release of the archetype in Maven Central,
 * read with the application server's REST client. Runs in the server.
 */
@AppServerLifecycle
class ArchetypeUpdateIT {
    @Inject
    ArchetypeUpdater updater;

    @Test
    void usesLatestRelease() throws Exception {
        assertEquals(updater.load(updater.releaseVersion()), updater.getArchetype());
    }
}
