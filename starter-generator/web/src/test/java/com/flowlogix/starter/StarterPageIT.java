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
import com.flowlogix.util.ShrinkWrapManipulator;
import org.eu.ingwar.tools.arquillian.extension.suite.annotations.ArquillianSuiteDeployment;
import org.jboss.arquillian.container.test.api.RunAsClient;
import org.jboss.arquillian.container.test.api.Deployment;
import org.jboss.arquillian.graphene.page.Page;
import org.jboss.arquillian.test.api.ArquillianResource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.jboss.shrinkwrap.api.asset.StringAsset;
import org.jboss.shrinkwrap.api.spec.WebArchive;
import java.net.URL;
import static com.flowlogix.starter.StarterPage.FEATURES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.jboss.arquillian.graphene.Graphene.guardAjax;

@RunAsClient
@Tag("UserInterface")
@AppServerLifecycle
@ArquillianSuiteDeployment
class StarterPageIT {
    @ArquillianResource
    private URL baseURL;

    @Page
    private StarterPage page;

    @SuppressWarnings("unused")
    @Deployment
    static WebArchive deploy() {
        // with the tests that run in the server, which share this deployment
        return ShrinkWrapManipulator.addTestClasses(ShrinkWrapManipulator.<WebArchive>createDeployment()
                .addAsResource(new StringAsset("""
                        com.flowlogix.starter.cache-warmup-delay-ms=100
                        com.flowlogix.starter.cache-warmup-enabled=false
                        """), "META-INF/microprofile-config.properties"));
    }

    @BeforeEach
    void openStarterPage() {
        page.open(baseURL);
    }

    @Test
    void defaults() {
        assertThat(page.getWebDriver().getTitle()).isEqualTo("JStarter: Java and Jakarta EE Project Starter");
        assertThat(page.getGenerateButtons()).hasSize(2);
        assertThat(page.textInputs()).allSatisfy(input -> assertThat(input.getDomProperty("value")).isEmpty());
        assertThat(page.getOtherPackagingType()).isEmpty();
        assertThat(page.curlCommand())
                .as("Default curl uses the bare endpoint without redundant parameters or a trailing slash")
                .isEqualTo("curl -o \"starter.zip\" \"%sapi/generate\"".formatted(baseURL));
        assertThat(page.jstarterCommand()).as("Default command has no redundant options").isEqualTo("jstarter");
        assertThat(page.mavenCommand())
                .as("Direct Maven invocation retains the generator's defaults")
                .startsWith("mvn archetype:generate ")
                .contains("-DarchetypeGroupId=\"com.flowlogix.archetypes\"",
                        "-DarchetypeArtifactId=\"starter\"", "-DarchetypeVersion=\"LATEST\"",
                        "-DgroupId=\"com.example\"", "-DartifactId=\"starter\"",
                        "-Dpackage=\"com.example.starter\"", "-DbaseType=\"payara\"", "-DpackagingType=\"war\"")
                .doesNotContain("outputDirectory");
    }

    @Test
    void projectConfiguration() {
        page.getArtifact().sendKeys(" MyApp ");
        page.getGroup().sendKeys("com.Acme");
        page.getProjectName().sendKeys("My App");
        page.getPackageName().sendKeys("com.acme.MyApp");
        page.getVersion().sendKeys("2.0");
        page.getArchetypeVersion().sendKeys("154");
        page.updateCommands();

        assertThat(page.curlCommand()).contains("-o \"myapp.zip\"",
                "group=com.acme", "artifact=myapp", "projectName=My%20App", "package=com.acme.myapp",
                "version=2.0", "archetypeVersion=154");
        assertThat(page.jstarterCommand()).startsWith("jstarter ").contains("--group=com.acme",
                "--artifact=myapp", "--projectName=\"My App\"", "--package=com.acme.myapp",
                "--projectVersion=2.0", "--archetypeVersion=154");
        assertThat(page.mavenCommand()).contains("-DarchetypeVersion=\"154\"", "-DgroupId=\"com.acme\"",
                "-DartifactId=\"myapp\"", "-DprojectName=\"My App\"", "-Dpackage=\"com.acme.myapp\"",
                "-Dversion=\"2.0\"");
    }

    @Test
    void baseType() {
        page.selectBaseType("GlassFish");
        assertThat(page.curlCommand()).contains("baseType=glassfish");
        assertThat(page.mavenCommand()).contains("-DbaseType=\"glassfish\"");
    }

    @Test
    void jarPackaging() {
        page.selectPackagingType("JAR");
        assertThat(page.getOtherPackagingType()).isEmpty();
        // the generator defaults to war, so jar has to be explicit
        assertThat(page.curlCommand()).contains("packagingType=jar");
        assertThat(page.mavenCommand()).contains("-DpackagingType=\"jar\"");
    }

    @Test
    void otherPackaging() {
        page.selectPackagingType("Other");
        assertThat(page.getOtherPackagingType()).hasSize(1);
        page.getOtherPackagingType().getFirst().sendKeys("POM");
        page.updateCommands();
        assertThat(page.curlCommand()).contains("packagingType=pom");
        assertThat(page.mavenCommand()).contains("-DpackagingType=\"pom\"");

        page.selectPackagingType("EAR");
        assertThat(page.getOtherPackagingType()).isEmpty();
        assertThat(page.curlCommand()).contains("packagingType=ear");
    }

    @Test
    void features() {
        for (String feature : FEATURES) {
            page.toggleFeature(feature);
            assertThat(page.curlCommand()).contains(feature + "=false");
            assertThat(page.mavenCommand()).contains("-D%s=\"false\"".formatted(feature));
        }
        page.toggleFeature("useShiro");
        assertThat(page.curlCommand()).as("Restoring a default removes its curl parameter")
                .doesNotContain("useShiro=").contains("useAgenticAI=false");
    }

    @Test
    void commandsAreEscaped() {
        page.getProjectName().sendKeys("<b>$(id)");
        page.getArtifact().sendKeys("<i>$(id)");
        page.updateCommands();
        assertThat(page.jstarterCommand()).contains("--projectName='<b>$(id)'", "--artifact='<i>$(id)'");
        assertThat(page.curlCommand()).contains("-o '<i>$(id).zip'");
        assertThat(page.mavenCommand()).contains("-DprojectName='<b>$(id)'", "-DartifactId='<i>$(id)'");
    }

    @Test
    void pathTraversalRejected() {
        guardAjax(page.getArtifact()).sendKeys("../evil");
        guardAjax(page.getGroup()).sendKeys("com.acme");
        page.updateCommandsRejected();
        assertThat(page.curlCommand()).doesNotContain("evil");
        assertThat(page.mavenCommand()).doesNotContain("evil");
    }

    @Test
    void resetFields() {
        // Waits for its delayed request, which must not overlap with the reset
        guardAjax(page.getArtifact()).sendKeys("myapp");
        page.toggleFeature("useShiro");
        assertThat(page.curlCommand()).contains("artifact=myapp", "useShiro=false");

        page.reset();
        assertThat(page.getArtifact().getDomProperty("value")).isEmpty();
        assertThat(page.curlCommand()).as("Reset restores the default download command")
                .isEqualTo("curl -o \"starter.zip\" \"%sapi/generate\"".formatted(baseURL));
    }
}
