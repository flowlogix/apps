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

import com.flowlogix.starter.ArchetypeCache.Result.InvalidRecord;
import com.flowlogix.starter.ArchetypeCache.WarmupBudget;
import com.flowlogix.starter.ArchetypeGenerator;
import com.flowlogix.starter.ArchetypeCache;
import com.flowlogix.starter.ArchetypeUpdater;
import com.flowlogix.starter.common.ArchetypeMetadata;
import com.flowlogix.starter.common.DownloadRequest;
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
import org.omnifaces.util.Faces;
import org.primefaces.model.DefaultStreamedContent;
import org.primefaces.model.StreamedContent;
import java.io.Serial;
import java.io.Serializable;
import java.net.MalformedURLException;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import java.util.stream.Stream;
import static com.flowlogix.starter.ArchetypeGenerator.Parameter;
import static com.flowlogix.starter.common.StarterParameters.ARCHETYPE_VERSION;
import static com.flowlogix.starter.common.StarterParameters.ARTIFACT;
import static com.flowlogix.starter.common.StarterParameters.BASE_TYPE;
import static com.flowlogix.starter.common.StarterParameters.DEFAULT_ARTIFACT;
import static com.flowlogix.starter.common.StarterParameters.defaultValue;
import static com.flowlogix.starter.common.StarterParameters.GROUP;
import static com.flowlogix.starter.common.StarterParameters.PACKAGE;
import static com.flowlogix.starter.common.StarterParameters.PACKAGING_TYPE;

@Named("archetype")
@SessionScoped
public class ArchetypeCustomizer implements Serializable {
    @Serial
    private static final long serialVersionUID = 4L;

    @Inject
    @Delegate
    ArchetypeCache cache;
    @Inject
    ArchetypeUpdater updater;

    private final WarmupBudget warmupBudget = new WarmupBudget();
    @Delegate
    private Fields fields;

    private enum BaseType {
        BASE, INFRA, PAYARA, GLASSFISH, QUARKUS
    }

    /// What the user chose on the page.
    @Getter @Setter
    public static class Fields implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;
        /// The archetype's flags that the page offers, each bound to its field
        private static final List<Flag> FLAGS = List.of(
                new Flag("useShiro", Fields::isUseShiro, Fields::setUseShiro),
                new Flag("useAgenticAI", Fields::isUseAgenticAI, Fields::setUseAgenticAI),
                new Flag("useOmniFaces", Fields::isUseOmniFaces, Fields::setUseOmniFaces),
                new Flag("usePrimeFaces", Fields::isUsePrimeFaces, Fields::setUsePrimeFaces),
                new Flag("useLazyModel", Fields::isUseLazyModel, Fields::setUseLazyModel),
                new Flag("useMavenCache", Fields::isUseMavenCache, Fields::setUseMavenCache),
                new Flag("useCodeCoverage", Fields::isUseCodeCoverage, Fields::setUseCodeCoverage),
                new Flag("useArquillianGraphene", Fields::isUseArquillianGraphene, Fields::setUseArquillianGraphene));

        private record Flag(String name, Predicate<Fields> value, BiConsumer<Fields, Boolean> setter) { }

        private String artifact = "";
        private String group = "";
        private String projectName = "";
        private String packageName = "";
        private BaseType baseType;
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
            baseType = BaseType.valueOf(defaultValue(archetype, BASE_TYPE).toUpperCase());
            packagingType = defaultValue(archetype, PACKAGING_TYPE);
            FLAGS.forEach(flag -> flag.setter().accept(this, Boolean.parseBoolean(defaultValue(archetype, flag.name()))));
        }

        public List<Parameter> getParameters(boolean forCurl) {
            return Stream.concat(Stream.of(
                    new Parameter(forCurl ? GROUP : "groupId", group.toLowerCase()),
                    new Parameter(forCurl ? ARTIFACT : "artifactId", artifact.toLowerCase()),
                    new Parameter("projectName", projectName),
                    new Parameter(PACKAGE, packageName.toLowerCase()),
                    new Parameter(BASE_TYPE, baseType.name().toLowerCase()),
                    new Parameter(PACKAGING_TYPE, processPackagingType()),
                    new Parameter("version", version),
                    new Parameter(ARCHETYPE_VERSION, archetypeVersion)),
                    FLAGS.stream().map(flag -> new Parameter(flag.name(), Boolean.toString(flag.value().test(this)))))
                    .toList();
        }

        /// Whether the page offers a packaging choice. Quarkus projects always use quarkus packaging.
        public boolean isPackagingSelectable() {
            return baseType != BaseType.QUARKUS;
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
    }

    // here rather than in Fields, because validation looks for it on the bean that the page uses
    @Pattern(regexp = "^(?!.*(?:\\.{2}|/)).*$", message = "Invalid path: Path traversal attempt detected")
    public String getArtifact() {
        return fields.artifact;
    }

    public StreamedContent getDownload() {
        return switch (cache.download(getParameters(false))) {
            case InvalidRecord _ -> {
                Faces.redirect(Faces.getRequestURL());
                yield null;
            }
            case ArchetypeCache.Result.Download download -> DefaultStreamedContent.builder()
                    .name("%s.zip".formatted(getArtifact().isBlank() ? DEFAULT_ARTIFACT : getArtifact().toLowerCase().trim()))
                    .contentType(MediaType.APPLICATION_OCTET_STREAM)
                    .writer(download::write)
                    .build();
        };
    }

    public void warmCache() {
        cache.warm(getParameters(false), warmupBudget);
    }

    /// Whether a parameter applies to the chosen base type, so the commands leave out those that do not.
    private boolean isApplicable(Parameter parameter) {
        return isPackagingSelectable() || !PACKAGING_TYPE.equals(parameter.key());
    }

    /// The choices that differ from the generator's defaults.
    private Map<String, String> customizedParameters() {
        var defaults = ArchetypeGenerator.defaults(updater.getArchetype());
        return getParameters(true).stream()
                .filter(this::isApplicable)
                .filter(parameter -> !Objects.equals(defaults.get(parameter.key()),
                        Objects.toString(parameter.value(), "").trim()))
                .collect(LinkedHashMap::new,
                        (map, parameter) -> map.put(parameter.key(), parameter.value()), Map::putAll);
    }

    public String getJstarterCommand() {
        return DownloadRequest.jstarterCommand(customizedParameters());
    }

    public String getCurlCommand() throws MalformedURLException {
        var baseURL = Faces.isRequestSecure()
                ? ShrinkWrapManipulator.toHttpsURL(URI.create(Faces.getRequestBaseURL()).toURL())
                : Faces.getRequestBaseURL();
        return DownloadRequest.curlCommand(DownloadRequest.url(
                DownloadRequest.endpoint(baseURL.toString()), customizedParameters()),
                getArtifact().isBlank() ? DEFAULT_ARTIFACT : getArtifact().toLowerCase().trim());
    }

    public String getMavenCommand() {
        // Keep explicit defaults because this command bypasses the generator's custom defaults.
        return String.join(" ", ArchetypeGenerator.generateMavenCommandLine(updater.getArchetype(), getParameters(false).stream()
                .filter(this::isApplicable).toList(), null));
    }

    /// Keeps the session, which other requests may be using.
    public void resetFields() {
        fields = new Fields(updater.getArchetype());
    }
}
