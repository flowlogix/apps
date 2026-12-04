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

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.junit.jupiter.api.Assertions.assertEquals;

class ShellTest {
    @ParameterizedTest
    @CsvSource(quoteCharacter = '|', value = {
            "com.acme, com.acme",
            "My App, 'My App'",
            "Bob's $HOME, 'Bob''s $HOME'",
            "-dash, '-dash'"
    })
    void powerShellQuotesOnlyIfNeeded(String value, String quoted) {
        assertEquals(quoted, Shell.POWERSHELL.quoteIfNeeded(value));
    }

    @ParameterizedTest
    @CsvSource(quoteCharacter = '|', value = {
            "--artifact, my-app, --artifact=my-app",
            "--group, com.acme, '--group=com.acme'",
            "--projectName, My App, '--projectName=My App'"
    })
    void powerShellQuotesWholeOptions(String name, String value, String option) {
        assertEquals(option, Shell.POWERSHELL.option(name, value));
    }
}
