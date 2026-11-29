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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DownloadRequestTest {
    @Test
    void putsTheParametersInThePath() {
        var parameters = new LinkedHashMap<String, String>();
        parameters.put("group", "com.acme");
        parameters.put("artifact", "my-app");

        assertEquals("https://example.com/sg/generate/;group=com.acme;artifact=my-app",
                DownloadRequest.url("https://example.com/sg/generate", parameters));
        assertEquals("https://example.com/sg/generate/;group=com.acme;artifact=my-app",
                DownloadRequest.url("https://example.com/sg/generate/", parameters));
    }

    @Test
    void encodesValuesThatWouldBreakThePath() {
        assertEquals("https://example.com/;projectName=My%20Project%3B%20v%3D2%2F3",
                DownloadRequest.url("https://example.com/", Map.of("projectName", "My Project; v=2/3")));
    }

    @Test
    void leavesOutBlankParametersAndTrimsTheOthers() {
        var parameters = new LinkedHashMap<String, String>();
        parameters.put("group", null);
        parameters.put("artifact", " my-app ");
        parameters.put("version", " ");

        assertEquals("https://example.com/;artifact=my-app", DownloadRequest.url("https://example.com/", parameters));
    }

    @Test
    void removesTrailingSlashWhenThereAreNoParameters() {
        assertEquals("https://example.com/sg/generate",
                DownloadRequest.url("https://example.com/sg/generate/", Map.of()));
    }

    @Test
    void jstarterCommandLeavesOutBlankParametersAndRenamesVersion() {
        var parameters = new LinkedHashMap<String, String>();
        parameters.put("group", " ");
        parameters.put("artifact", " my-app ");
        parameters.put("projectName", "My App");
        parameters.put("version", "2.0");
        parameters.put("archetypeVersion", null);

        assertEquals("jstarter --artifact=my-app --projectName=\"My App\" --projectVersion=2.0",
                DownloadRequest.jstarterCommand(parameters));
    }

    @ParameterizedTest
    @CsvSource(quoteCharacter = '|', value = {
            "Bob's App, \"Bob's App\"",
            "Say \"Hi\", 'Say \"Hi\"'",
            "Bob's $HOME, 'Bob'\\''s $HOME'"
    })
    void jstarterCommandQuotesForTheShell(String value, String quoted) {
        assertEquals("jstarter --projectName=" + quoted, DownloadRequest.jstarterCommand(Map.of("projectName", value)));
    }
}
