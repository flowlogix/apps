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

import com.flowlogix.starter.common.ArchetypeMetadata;
import lombok.Getter;
import org.jboss.arquillian.drone.api.annotation.Drone;
import org.jboss.arquillian.graphene.fragment.Root;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.support.FindBy;
import java.net.URL;
import java.util.List;
import static org.jboss.arquillian.graphene.Graphene.guardAjax;
import static org.jboss.arquillian.graphene.Graphene.waitGui;

/**
 * Graphene page object for starter.xhtml.
 */
@Getter
public class StarterPage {
    static final List<String> FEATURES = ArchetypeMetadata.bundled().properties().stream()
            .map(ArchetypeMetadata.Property::key)
            .filter(key -> key.startsWith("use")).toList();

    @Drone
    private WebDriver webDriver;

    @FindBy(id = "starterForm:artifact")
    private WebElement artifact;

    @FindBy(id = "starterForm:group")
    private WebElement group;

    @FindBy(id = "starterForm:projectName")
    private WebElement projectName;

    @FindBy(id = "starterForm:packageName")
    private WebElement packageName;

    @FindBy(id = "starterForm:version")
    private WebElement version;

    @FindBy(id = "starterForm:archetypeVersion")
    private WebElement archetypeVersion;

    @FindBy(css = "#starterForm\\:baseType label")
    private List<WebElement> baseTypeLabels;

    @FindBy(css = "#starterForm\\:packagingType label")
    private List<WebElement> packagingTypeLabels;

    @FindBy(css = ".field-checkbox > .ui-chkbox")
    private List<FeatureCheckbox> featureCheckboxes;

    // only rendered when packaging type is other
    @FindBy(id = "starterForm:otherPackagingTypeInput")
    private List<WebElement> otherPackagingType;

    @FindBy(className = "download-button")
    private List<WebElement> generateButtons;

    @FindBy(id = "starterForm:updateCommands")
    private WebElement updateCommandsButton;

    @FindBy(id = "resetForm:reset")
    private WebElement resetButton;

    @FindBy(id = "starterForm:commandTabs:jstarterCommand")
    private WebElement jstarterCommandLabel;

    @FindBy(id = "starterForm:commandTabs:downloadCommand")
    private WebElement downloadCommandLabel;

    @FindBy(id = "starterForm:commandTabs:mavenCommand")
    private WebElement mavenCommandLabel;

    @FindBy(id = "starterForm:commandTabs:agentCommand")
    private WebElement agentPromptLabel;

    @FindBy(id = "starterForm:commandTabs:shareCommand")
    private WebElement shareLinkLabel;

    @FindBy(xpath = "//*[@id = 'starterForm:shell']//div[normalize-space() = 'PowerShell']")
    private WebElement powerShellButton;

    @FindBy(xpath = "//ul[@role = 'tablist']//a[normalize-space() = 'Download']")
    private WebElement downloadTab;

    @FindBy(css = "#starterForm\\:commandTabs\\:unzip .ui-chkbox-box")
    private WebElement unzipCheckbox;

    /**
     * Opens the page with a new session, because the backing bean is session scoped.
     */
    public void open(URL baseURL) {
        webDriver.get(baseURL + "starter");
        webDriver.manage().deleteAllCookies();
        webDriver.get(baseURL + "starter");
        // p:focus moves the focus once the page is loaded, typing before that ends up in the wrong field
        waitGui(webDriver).until(driver -> artifact.equals(driver.switchTo().activeElement()));
    }

    public List<WebElement> textInputs() {
        return List.of(artifact, group, projectName, packageName, version, archetypeVersion);
    }

    public String jstarterCommand() {
        return jstarterCommandLabel.getDomProperty("textContent");
    }

    public String downloadCommand() {
        return downloadCommandLabel.getDomProperty("textContent");
    }

    public String mavenCommand() {
        return mavenCommandLabel.getDomProperty("textContent");
    }

    public String agentPrompt() {
        return agentPromptLabel.getDomProperty("textContent");
    }

    public String shareLink() {
        return shareLinkLabel.getDomProperty("textContent");
    }

    /// Writes the commands for PowerShell.
    public void selectPowerShell() {
        guardAjax(powerShellButton).click();
    }

    /// Toggles the unzip option, which is on the download tab.
    public void toggleUnzip() {
        guardAjax(downloadTab).click();
        guardAjax(unzipCheckbox).click();
    }

    /// Opens the page with a shared link.
    public void openLink(String link) {
        webDriver.get(link);
        waitGui(webDriver).until(driver -> artifact.equals(driver.switchTo().activeElement()));
    }

    public void updateCommands() {
        guardAjax(updateCommandsButton).click();
    }

    /// For input that client side validation rejects: it marks the field instead of sending a request.
    /// Waiting for the mark is quicker than `guardNoRequest`, which passes only once its whole timeout has run out.
    public void updateCommandsRejected(WebElement field) {
        updateCommandsButton.click();
        waitGui(webDriver).until().element(field).attribute("class").contains("ui-state-error");
    }

    public void reset() {
        guardAjax(resetButton).click();
    }

    public void selectBaseType(String label) {
        clickLabel(baseTypeLabels, label);
    }

    public void selectPackagingType(String label) {
        clickLabel(packagingTypeLabels, label);
    }

    public void toggleFeature(String feature) {
        featureCheckboxes.stream().filter(checkbox -> checkbox.feature().equals(feature))
                .findFirst().orElseThrow().toggle();
    }

    private static void clickLabel(List<WebElement> labels, String label) {
        guardAjax(labels.stream().filter(candidate -> candidate.getText().equals(label))
                .findFirst().orElseThrow()).click();
    }

    /// A feature's checkbox, named by the feature it turns on.
    public static class FeatureCheckbox {
        @Root
        private WebElement root;

        @FindBy(className = "ui-chkbox-box")
        private WebElement box;

        public String feature() {
            return root.getDomAttribute("id").substring("starterForm:".length());
        }

        public void toggle() {
            guardAjax(box).click();
        }
    }
}
