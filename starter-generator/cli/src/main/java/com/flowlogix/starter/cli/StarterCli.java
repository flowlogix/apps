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
package com.flowlogix.starter.cli;

import com.flowlogix.starter.cli.GeneratorClient.GeneratorException;
import com.flowlogix.starter.common.DownloadRequest;
import io.quarkus.picocli.runtime.annotations.TopCommand;
import io.quarkus.runtime.annotations.RegisterForReflection;
import jakarta.json.bind.Jsonb;
import jakarta.json.bind.JsonbBuilder;
import jakarta.json.bind.JsonbConfig;
import jakarta.json.bind.annotation.JsonbProperty;
import jakarta.json.bind.annotation.JsonbPropertyOrder;
import lombok.RequiredArgsConstructor;
import org.eclipse.microprofile.config.ConfigProvider;
import picocli.CommandLine.Command;
import picocli.CommandLine.IVersionProvider;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.Callable;

/**
 * CLI front end for JStarter, the Java or Jakarta EE Starter by Flow Logix.
 *
 * <p>It hands the options to the start.flowlogix.com generator, so the same options produce the same project
 * as the web page does, and the generator alone decides which values are valid.
 */
@TopCommand
@Command(name = "jstarter", mixinStandardHelpOptions = true, versionProvider = StarterCli.BuildVersion.class,
        usageHelpAutoWidth = true,
        description = "Creates a Java or Jakarta EE project with JStarter, the Starter by Flow Logix.",
        exitCodeListHeading = "%nExit codes:%n",
        exitCodeList = {"0:Project created (or request printed, with --dry-run)",
                "1:Generation failed: target directory exists, or the generator failed or could not be reached",
                "2:Invalid input, refused by the command line or by the generator"},
        footer = "%nPrivacy policy: https://docs.flowlogix.com/privacy")
@RequiredArgsConstructor
public class StarterCli implements Callable<Integer> {
    private static final String NEXT_STEP = "cd %s && ./mvnw verify";
    private static final String MAKE_DIR = "mkdir -p %s && ";
    private static final String UNPACK = "unzip -q %1$s -d %2$s && rm %1$s";

    @Spec
    CommandSpec spec;

    @Option(names = {"-o", "--output-dir"}, paramLabel = "<dir>", defaultValue = ".",
            description = "Where the project directory is created (default: current directory)")
    Path outputDir;

    @Option(names = "--generator-url", paramLabel = "<url>", defaultValue = "https://start.flowlogix.com/sg/",
            description = "Starter generator base URL (default: ${DEFAULT-VALUE})")
    URI generatorUrl;

    @Option(names = "--dry-run", description = "Print the equivalent curl command and exit")
    boolean dryRun;

    @Option(names = "--json", description = "On success, print only a JSON object with the project directory "
            + "and the next step, and with --dry-run, the commands that download and unpack it. "
            + "With --help, print the options and their defaults. For programs reading the output")
    boolean json;

    final Jsonb jsonb = JsonbBuilder.create(new JsonbConfig().withFormatting(true));
    private final GeneratorOptions options;

    /// What a successful run prints: text, or with `--json`, the record itself.
    @RegisterForReflection
    public sealed interface Result {
        /// A created project, and the command that builds and verifies it.
        // JSON-B reads the records reflectively, which a native image only allows when registered
        @JsonbPropertyOrder({"projectDir", "nextStep"})
        record Created(String projectDir, String nextStep) implements Result { }

        /// A project that would be created, and the commands that download, unpack, then build and verify it.
        @JsonbPropertyOrder({"projectDir", "curlCommand", "unpackCommand", "nextStep"})
        record DryRun(String projectDir, String curlCommand, String unpackCommand, String nextStep) implements Result { }

        /// An option of the generator, as printed with `--help --json`. Values that don't apply are null, and left out.
        @JsonbPropertyOrder({"defaultValue", "pattern", "flag"})
        record HelpOption(@JsonbProperty("default") String defaultValue, String pattern, Boolean flag) { }
    }

    /** Reports the version of the build. */
    static class BuildVersion implements IVersionProvider {
        @Override
        public String[] getVersion() {
            return new String[] {"jstarter "
                    + ConfigProvider.getConfig().getValue("application.version", String.class)};
        }
    }

    @Override
    public Integer call() {
        Path projectDir = outputDir.resolve(options.artifact()).toAbsolutePath().normalize();
        if (Files.exists(projectDir)) {
            GeneratorOptions.error(spec.commandLine(), "Directory '%s' already exists. "
                    .formatted(projectDir) + "Choose another --artifact or --output-dir.");
            return 1;
        }

        String nextStep = NEXT_STEP.formatted(DownloadRequest.quoteIfNeeded(projectDir.toString()));
        Map<String, String> parameters = options.parameters();
        URI downloadUrl = URI.create(DownloadRequest.endpoint(generatorUrl.toString()));
        if (dryRun) {
            String curlCommand = DownloadRequest.curlCommand(
                    DownloadRequest.url(downloadUrl.toString(), parameters), options.artifact());
            Path parentDir = projectDir.getParent();
            String unpackDir = DownloadRequest.quoteIfNeeded(parentDir.toString());
            String unpackCommand = (Files.exists(parentDir) ? "" : MAKE_DIR.formatted(unpackDir))
                    + UNPACK.formatted(DownloadRequest.quoteIfNeeded(options.artifact() + ".zip"), unpackDir);
            print(new Result.DryRun(projectDir.toString(), curlCommand, unpackCommand, nextStep));
            return 0;
        }

        if (!json) {
            spec.commandLine().getOut().printf("Generating %s through %s, this takes a few seconds...%n",
                    projectDir, generatorUrl.getHost());
        }
        try {
            new GeneratorClient(URI.create(DownloadRequest.apiEndpoint(generatorUrl.toString())))
                    .generate(parameters, projectDir);
        } catch (GeneratorException e) {
            GeneratorOptions.error(spec.commandLine(), e.getMessage());
            // 2 only for a rejection, so that it keeps meaning invalid input
            return e.isRejected() ? 2 : 1;
        }
        print(new Result.Created(projectDir.toString(), nextStep));
        return 0;
    }

    private void print(Result result) {
        spec.commandLine().getOut().println(json ? jsonb.toJson(result) : switch (result) {
            case Result.Created(var projectDir, var nextStep) -> "Created %s%n  %s".formatted(projectDir, nextStep);
            case Result.DryRun(_, var curlCommand, _, _) -> curlCommand;
        });
    }
}
