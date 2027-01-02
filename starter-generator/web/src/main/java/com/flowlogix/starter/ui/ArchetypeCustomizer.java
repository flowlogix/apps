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

import com.flowlogix.starter.ArchetypeCache;
import com.flowlogix.starter.ArchetypeCache.WarmupBudget;
import com.flowlogix.starter.ArchetypeGenerator;
import com.flowlogix.starter.ArchetypeUpdater;
import com.flowlogix.starter.common.ArchetypeMetadata;
import com.flowlogix.starter.common.ArchetypeMetadata.Property;
import com.flowlogix.starter.common.DownloadRequest;
import com.flowlogix.starter.common.Shell;
import com.flowlogix.starter.common.StarterParameters;
import com.flowlogix.util.ShrinkWrapManipulator;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.SessionScoped;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import jakarta.validation.constraints.Pattern;
import jakarta.ws.rs.core.MediaType;
import lombok.Getter;
import lombok.Setter;
import lombok.experimental.Delegate;
import org.apache.commons.lang3.StringUtils;
import org.omnifaces.util.Faces;
import org.primefaces.model.DefaultStreamedContent;
import org.primefaces.model.StreamedContent;
import java.io.Serial;
import java.io.Serializable;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import static com.flowlogix.starter.ArchetypeGenerator.Parameter;
import static com.flowlogix.starter.common.StarterParameters.ARCHETYPE_VERSION;
import static com.flowlogix.starter.common.StarterParameters.ARTIFACT;
import static com.flowlogix.starter.common.StarterParameters.ARTIFACT_ID;
import static com.flowlogix.starter.common.StarterParameters.BASE_TYPE;
import static com.flowlogix.starter.common.StarterParameters.DEFAULT_ARTIFACT;
import static com.flowlogix.starter.common.StarterParameters.defaultValue;
import static com.flowlogix.starter.common.StarterParameters.GROUP;
import static com.flowlogix.starter.common.StarterParameters.GROUP_ID;
import static com.flowlogix.starter.common.StarterParameters.PACKAGE;
import static com.flowlogix.starter.common.StarterParameters.PACKAGING_TYPE;
import static com.flowlogix.starter.common.StarterParameters.PACKAGING_TYPES;
import static com.flowlogix.starter.common.StarterParameters.PROJECT_NAME;
import static com.flowlogix.starter.common.StarterParameters.VERSION;
import static java.util.function.Predicate.not;

@Named("archetype")
@SessionScoped
public class ArchetypeCustomizer implements Serializable {
    @Serial
    private static final long serialVersionUID = 4L;
    private static final String AGENT_PROMPT =
            "Use the flowlogix-new-project skill (https://github.com/flowlogix/skills) to create a new project";

    @Inject
    @Delegate
    ArchetypeCache cache;
    @Inject
    ArchetypeUpdater updater;

    private final WarmupBudget warmupBudget = new WarmupBudget();
    @Delegate
    private Fields fields;
    /// Shell that the commands are written for, which outlasts a reset of the fields
    @Getter @Setter
    private Shell shell;
    /// Whether the download command unpacks the archive too, which is what most people want
    @Getter @Setter
    private boolean unzip = true;

    /// What the user chose on the page
    @Getter @Setter
    public static class Fields implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;
        private static final List<Flag> FLAGS = List.of(
                new Flag("useShiro", Fields::isUseShiro, Fields::setUseShiro),
                new Flag("useAgenticAI", Fields::isUseAgenticAI, Fields::setUseAgenticAI),
                new Flag("useOmniFaces", Fields::isUseOmniFaces, Fields::setUseOmniFaces),
                new Flag("usePrimeFaces", Fields::isUsePrimeFaces, Fields::setUsePrimeFaces),
                new Flag("useLazyModel", Fields::isUseLazyModel, Fields::setUseLazyModel),
                new Flag("useMavenCache", Fields::isUseMavenCache, Fields::setUseMavenCache),
                new Flag("useCodeCoverage", Fields::isUseCodeCoverage, Fields::setUseCodeCoverage),
                new Flag("useArquillianGraphene", Fields::isUseArquillianGraphene, Fields::setUseArquillianGraphene));

        /// By the parameter names of the download endpoint
        private static final Map<String, BiConsumer<Fields, String>> LINK_PARAMETERS = linkParameters();

        private record Flag(String name, Predicate<Fields> value, BiConsumer<Fields, Boolean> setter) { }

        private String artifact = "";
        private String group = "";
        private String projectName = "";
        private String packageName = "";
        private String baseType;
        private String packagingType;
        private String otherPackagingType = "";
        private String version;
        private String archetypeVersion;

        private boolean useShiro;
        private boolean useAgenticAI;
        private boolean useOmniFaces;
        private boolean usePrimeFaces;
        private boolean useLazyModel;
        private boolean useMavenCache;
        private boolean useCodeCoverage;
        private boolean useArquillianGraphene;

        /// Initial choices are the generator's defaults, so the page, the CLI and a bare request agree
        Fields(ArchetypeMetadata archetype) {
            baseType = defaultValue(archetype, BASE_TYPE);
            packagingType = defaultValue(archetype, PACKAGING_TYPE);
            FLAGS.forEach(flag -> flag.setter().accept(this, Boolean.parseBoolean(defaultValue(archetype, flag.name()))));
        }

        public List<Parameter> getParameters(boolean forCurl) {
            return Stream.concat(Stream.of(
                    new Parameter(forCurl ? GROUP : GROUP_ID, group.toLowerCase()),
                    new Parameter(forCurl ? ARTIFACT : ARTIFACT_ID, artifact.toLowerCase()),
                    new Parameter(PROJECT_NAME, projectName),
                    new Parameter(PACKAGE, packageName.toLowerCase()),
                    new Parameter(BASE_TYPE, baseType),
                    new Parameter(PACKAGING_TYPE, processPackagingType()),
                    new Parameter(VERSION, version),
                    new Parameter(ARCHETYPE_VERSION, archetypeVersion)),
                    FLAGS.stream().map(flag -> new Parameter(flag.name(), Boolean.toString(flag.value().test(this)))))
                    .toList();
        }

        /// Values the archetype does not accept are left at their defaults.
        void applySharedLink(Map<String, String> parameters, ArchetypeMetadata archetype) {
            parameters.forEach((key, value) -> {
                var setter = LINK_PARAMETERS.get(key);
                if (setter != null) {
                    setter.accept(this, value.trim());
                }
            });
            if (!archetype.property(BASE_TYPE).map(Property::validationRegex).map(baseType::matches).orElse(true)) {
                baseType = defaultValue(archetype, BASE_TYPE);
            }
        }

        private static Map<String, BiConsumer<Fields, String>> linkParameters() {
            var parameters = new HashMap<String, BiConsumer<Fields, String>>();
            parameters.put(GROUP, Fields::setGroup);
            parameters.put(ARTIFACT, Fields::setArtifact);
            parameters.put(PROJECT_NAME, Fields::setProjectName);
            parameters.put(PACKAGE, Fields::setPackageName);
            parameters.put(VERSION, Fields::setVersion);
            parameters.put(ARCHETYPE_VERSION, Fields::setArchetypeVersion);
            parameters.put(BASE_TYPE, (fields, value) -> fields.setBaseType(value.toLowerCase()));
            parameters.put(PACKAGING_TYPE, Fields::applyPackagingType);
            FLAGS.forEach(flag -> parameters.put(flag.name(),
                    (fields, value) -> flag.setter().accept(fields, Boolean.parseBoolean(value))));
            return Map.copyOf(parameters);
        }

        private void applyPackagingType(String value) {
            if (PACKAGING_TYPES.stream().anyMatch(value::equalsIgnoreCase)) {
                packagingType = value.toLowerCase();
            } else {
                packagingType = "other";
                otherPackagingType = value;
            }
        }

        /// Quarkus projects always use Quarkus packaging
        public boolean isPackagingSelectable() {
            return !"quarkus".equals(baseType);
        }

        private String processPackagingType() {
            return switch (packagingType) {
                case "other" -> otherPackagingType.toLowerCase();
                case null -> "";
                default -> packagingType.toLowerCase();
            };
        }
    }

    @PostConstruct
    void init() {
        fields = new Fields(updater.getArchetype());
        shell = Objects.toString(Faces.getRequestHeader("User-Agent"), "").contains("Windows")
                ? Shell.POWERSHELL : Shell.POSIX;
    }

    /// Opens a shared link: its choices replace the current ones, then the page reloads without them,
    /// so that reloading it later does not undo what the user changed since.
    public void applyLink() {
        Map<String, String> parameters = Faces.getRequestParameterMap();
        if (parameters.keySet().stream().anyMatch(Fields.LINK_PARAMETERS::containsKey)) {
            fields = new Fields(updater.getArchetype());
            fields.applySharedLink(parameters, updater.getArchetype());
            Faces.redirect(Faces.getRequestURL());
        }
    }

    // here rather than in Fields, because validation looks for it on the bean that the page uses
    @Pattern(regexp = "^(?!.*(?:\\.{2}|/)).*$", message = "Invalid path: Path traversal attempt detected")
    public String getArtifact() {
        return fields.artifact;
    }

    /// A failed generation shows the error page, with Maven's output as the message
    public StreamedContent getDownload() {
        return DefaultStreamedContent.builder().name(artifactName() + ".zip")
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .writer(cache.download(getParameters(false))::write)
                .build();
    }

    public void warmCache() {
        cache.warm(getParameters(false), warmupBudget);
    }

    private boolean isApplicable(Parameter parameter) {
        return isPackagingSelectable() || !PACKAGING_TYPE.equals(parameter.key());
    }

    /// The choices that are not blank and differ from the generator's defaults, trimmed
    private Map<String, String> customizedParameters() {
        var defaults = ArchetypeGenerator.defaults(updater.getArchetype());
        return getParameters(true).stream()
                .filter(this::isApplicable)
                .map(parameter -> new Parameter(parameter.key(), StringUtils.trimToEmpty(parameter.value())))
                .filter(not(parameter -> parameter.value().isEmpty() || parameter.value().equals(defaults.get(parameter.key()))))
                .collect(LinkedHashMap::new, (map, parameter) -> map.put(parameter.key(), parameter.value()), Map::putAll);
    }

    public String getJStarterCommand() {
        return DownloadRequest.jstarterCommand(shell, customizedParameters());
    }

    public String getDownloadCommand() throws MalformedURLException {
        String artifact = artifactName();
        return unzip ? DownloadRequest.downloadAndUnzipCommand(shell, getDownloadURL(), artifact)
                : DownloadRequest.downloadCommand(shell, getDownloadURL(), artifact);
    }

    public String getMavenCommand() {
        // Keep explicit defaults because this command bypasses the generator's custom defaults.
        return ArchetypeGenerator.mavenCommand(updater.getArchetype(), getParameters(false).stream()
                .filter(this::isApplicable).toList(), shell);
    }

    /// Link to this page with the current choices, which it sets when opened.
    public String getShareLink() throws MalformedURLException {
        String query = customizedParameters().entrySet().stream()
                .map(parameter -> "%s=%s".formatted(parameter.getKey(),
                        URLEncoder.encode(parameter.getValue(), StandardCharsets.UTF_8)))
                .collect(Collectors.joining("&"));
        return externalURL(Faces.getRequestURL()) + (query.isEmpty() ? "" : "?" + query);
    }

    /// A prompt for an AI coding agent. It names the JStarter skill, with where an agent without it can install it,
    /// and the choices by their JStarter option names. How to install, run and build is left to the skill.
    public String getAgentPrompt() {
        String options = customizedParameters().entrySet().stream()
                .map(parameter -> StarterParameters.optionName(parameter.getKey()) + "=" + parameter.getValue())
                .collect(Collectors.joining(", "));
        return AGENT_PROMPT + (options.isEmpty() ? "" : ": " + options);
    }

    private String artifactName() {
        return getArtifact().isBlank() ? DEFAULT_ARTIFACT : getArtifact().toLowerCase().trim();
    }

    private String getDownloadURL() throws MalformedURLException {
        return DownloadRequest.url(DownloadRequest.endpoint(externalURL(Faces.getRequestBaseURL())),
                customizedParameters());
    }

    /// The URL as the user sees it, which is HTTPS when the request came in over HTTPS through a proxy.
    private static String externalURL(String url) throws MalformedURLException {
        return Faces.isRequestSecure() ? ShrinkWrapManipulator.toHttpsURL(URI.create(url).toURL()).toString() : url;
    }

    /// Keeps the session, which other requests may be using.
    public void resetFields() {
        fields = new Fields(updater.getArchetype());
    }
}
