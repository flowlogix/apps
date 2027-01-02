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

import lombok.SneakyThrows;
import lombok.With;
import org.w3c.dom.Element;
import org.xml.sax.SAXException;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.stream.IntStream;

/**
 * Properties a version of the starter archetype declares, read from its own descriptor.
 *
 * @param version version of the archetype
 * @param properties its required properties, in the order it declares them
 * @param overrides defaults of a server that replace the archetype's, by property
 */
public record ArchetypeMetadata(String version, List<Property> properties, @With Map<String, String> overrides) {
    /** Path of the descriptor inside the archetype's jar. */
    public static final String DESCRIPTOR = "META-INF/maven/archetype-metadata.xml";
    private static final String BUNDLED_POM = "META-INF/maven/com.flowlogix.archetypes/starter/pom.properties";
    /// Not locked: a DocumentBuilderFactory is not guaranteed to be thread-safe,
    /// but the bundled archetype is read during class initialization and ArchetypeUpdater serializes the rest
    private static final DocumentBuilderFactory FACTORY = documentBuilderFactory();
    private static final ArchetypeMetadata BUNDLED = readBundled();

    /**
     * The archetype as it declares itself, without overrides.
     */
    public ArchetypeMetadata(String version, List<Property> properties) {
        this(version, properties, Map.of());
    }

    /**
     * A property of the archetype.
     *
     * @param key name of the property
     * @param defaultValue value the archetype uses when none is given, or {@code null}
     * @param validationRegex pattern a given value has to match, or {@code null}
     */
    public record Property(String key, String defaultValue, String validationRegex) { }

    /**
     * The archetype this build depends on.
     */
    public static ArchetypeMetadata bundled() {
        return BUNDLED;
    }

    public Optional<Property> property(String key) {
        return properties.stream().filter(property -> property.key().equals(key)).findFirst();
    }

    /**
     * Reads a version of the archetype from its {@value #DESCRIPTOR}.
     */
    @SneakyThrows({IOException.class, SAXException.class, ParserConfigurationException.class})
    public static ArchetypeMetadata read(String version, InputStream descriptor) {
        var nodes = FACTORY.newDocumentBuilder().parse(descriptor).getElementsByTagName("requiredProperty");
        return new ArchetypeMetadata(version, IntStream.range(0, nodes.getLength())
                .mapToObj(index -> (Element) nodes.item(index))
                .map(property -> new Property(property.getAttribute("key"),
                        text(property, "defaultValue"), text(property, "validationRegex")))
                .toList());
    }

    /**
     * The latest release of the archetype, read from its {@code maven-metadata.xml} in a repository.
     */
    @SneakyThrows({IOException.class, SAXException.class, ParserConfigurationException.class})
    public static String releaseVersion(InputStream mavenMetadata) {
        var release = FACTORY.newDocumentBuilder().parse(mavenMetadata).getElementsByTagName("release");
        if (release.getLength() == 0 || release.item(0).getTextContent().isBlank()) {
            throw new IOException("No release in maven-metadata.xml");
        }
        return release.item(0).getTextContent().strip();
    }

    @SneakyThrows(ParserConfigurationException.class)
    private static DocumentBuilderFactory documentBuilderFactory() {
        var factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        return factory;
    }

    private static ArchetypeMetadata readBundled() {
        var loader = ArchetypeMetadata.class.getClassLoader();
        try (var pom = loader.getResourceAsStream(BUNDLED_POM); var descriptor = loader.getResourceAsStream(DESCRIPTOR)) {
            var properties = new Properties();
            properties.load(pom);
            return read(properties.getProperty("version"), descriptor);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String text(Element element, String tag) {
        var nodes = element.getElementsByTagName(tag);
        return nodes.getLength() == 0 ? null : nodes.item(0).getTextContent();
    }
}
