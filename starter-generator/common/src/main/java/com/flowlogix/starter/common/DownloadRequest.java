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
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * A request to the generator's download endpoint, which takes its parameters as matrix parameters of the path.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
@SuppressWarnings("HideUtilityClassConstructor")
public class DownloadRequest {
    /** Application path of the generator's API. */
    public static final String API_PATH = "api";
    /** Relative path of the generator's download endpoint. */
    public static final String GENERATE_PATH = "generate";
    /** Relative path listing the archetype parameters the server accepts, as JSON, with their effective defaults. */
    public static final String PARAMETERS_PATH = "parameters";

    /**
     * A parameter the generator accepts, as the parameters endpoint describes it.
     *
     * @param key name of the parameter
     * @param defaultValue value the generator uses when none is given, or {@code null}
     * @param validationRegex pattern a given value has to match, or {@code null}
     * @param flag whether the parameter is a true or false switch
     */
    public record ParameterDescriptor(String key, String defaultValue, String validationRegex, boolean flag) {
        /**
         * Describes a property of the archetype, given the value the generator uses when it is left out.
         */
        public static ParameterDescriptor of(Property property, String defaultValue) {
            boolean flag = Stream.of(Boolean.TRUE, Boolean.FALSE).map(Object::toString).anyMatch(defaultValue::equals);
            return new ParameterDescriptor(property.key(), defaultValue, property.validationRegex(), flag);
        }
    }

    /** Appends the API path to the generator's base URL. */
    public static String apiEndpoint(String baseUrl) {
        return (baseUrl.isEmpty() || baseUrl.endsWith("/") ? baseUrl : baseUrl + "/") + API_PATH + "/";
    }

    /** Appends the download endpoint path to the generator's base URL. */
    public static String endpoint(String baseUrl) {
        return apiEndpoint(baseUrl) + GENERATE_PATH + "/";
    }

    /**
     * Builds the request URL. Blank parameters are left out, so the generator applies its own defaults to them.
     */
    public static String url(String endpoint, Map<String, String> parameters) {
        String path = parameters.entrySet().stream()
                .filter(parameter -> parameter.getValue() != null && !parameter.getValue().isBlank())
                .map(parameter -> "%s=%s".formatted(parameter.getKey(), encode(parameter.getValue().trim())))
                .collect(Collectors.joining(";"));
        return endpoint.replaceFirst("/$", "") + (path.isEmpty() ? "" : "/;" + path);
    }

    /**
     * The request as a curl command, which saves the archive under the artifact id.
     */
    public static String curlCommand(String url, String artifactId) {
        return "curl -o %s \"%s\"".formatted(shellQuote(artifactId + ".zip"), url);
    }

    /// The request as a command of the given shell, which saves the archive under the artifact id.
    public static String downloadCommand(Shell shell, String url, String artifactId) {
        return switch (shell) {
            case POSIX -> curlCommand(url, artifactId);
            case POWERSHELL -> "Invoke-RestMethod -Uri %s -OutFile %s"
                    .formatted(shell.quote(url), shell.quoteIfNeeded(artifactId + ".zip"));
        };
    }

    /// Downloads the archive and unpacks it into the current directory, where it creates the project's directory.
    public static String downloadAndUnzipCommand(Shell shell, String url, String artifactId) {
        String archive = shell.quoteIfNeeded(artifactId + ".zip");
        return switch (shell) {
            case POSIX -> "curl -fsS -o %1$s \"%2$s\" && unzip -q %1$s && rm %1$s".formatted(archive, url);
            // Windows PowerShell 5.1 has no '&&'
            case POWERSHELL -> "%s; Expand-Archive %s -DestinationPath .; Remove-Item %2$s"
                    .formatted(downloadCommand(shell, url, artifactId), archive);
        };
    }

    /**
     * The equivalent JStarter command line. Blank parameters are left out, so the generator applies its own defaults to them.
     */
    public static String jstarterCommand(Map<String, String> parameters) {
        return jstarterCommand(Shell.POSIX, parameters);
    }

    /// The equivalent JStarter command line for the given shell.
    /// Blank parameters are left out, so the generator applies its own defaults to them.
    public static String jstarterCommand(Shell shell, Map<String, String> parameters) {
        return Stream.concat(Stream.of("jstarter"), parameters.entrySet().stream()
                .filter(parameter -> parameter.getValue() != null && !parameter.getValue().isBlank())
                .map(parameter -> shell.option("--" + StarterParameters.optionName(parameter.getKey()),
                        parameter.getValue().trim()))).collect(Collectors.joining(" "));
    }

    /** Quotes a value for a POSIX command to paste, only if it needs it. */
    public static String quoteIfNeeded(String value) {
        return Shell.POSIX.quoteIfNeeded(value);
    }

    /**
     * Quotes a value for a POSIX command to paste. Double quotes work in every shell, Windows ones included, but do not
     * protect characters that POSIX shells expand inside them. Values with those get single quotes instead.
     */
    public static String shellQuote(String value) {
        return Shell.POSIX.quote(value);
    }

    /** Percent-encodes a matrix parameter value; in a path, '+' would not mean a space. */
    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
