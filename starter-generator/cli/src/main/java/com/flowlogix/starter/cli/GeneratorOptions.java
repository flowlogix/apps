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

import com.flowlogix.starter.common.ArchetypeMetadata;
import com.flowlogix.starter.common.DownloadRequest.ParameterDescriptor;
import com.flowlogix.starter.common.StarterParameters;
import com.flowlogix.starter.common.DownloadRequest;
import com.flowlogix.starter.cli.GeneratorClient.GeneratorException;
import com.flowlogix.starter.cli.StarterCli.Result.HelpOption;
import io.quarkus.picocli.runtime.PicocliCommandLineFactory;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import picocli.CommandLine;
import picocli.CommandLine.Help.Ansi;
import picocli.CommandLine.Help.Ansi.IStyle;
import picocli.CommandLine.Help.Ansi.Style;
import picocli.CommandLine.Help.ColorScheme;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Model.OptionSpec;
import picocli.CommandLine.ParseResult;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import static com.flowlogix.starter.common.StarterParameters.ARCHETYPE_VERSION;
import static com.flowlogix.starter.common.StarterParameters.ARTIFACT;
import static com.flowlogix.starter.common.StarterParameters.BASE_TYPE;
import static com.flowlogix.starter.common.StarterParameters.DEFAULT_ARTIFACT;
import static com.flowlogix.starter.common.StarterParameters.DEFAULT_GROUP;
import static com.flowlogix.starter.common.StarterParameters.GROUP;
import static com.flowlogix.starter.common.StarterParameters.LATEST;
import static com.flowlogix.starter.common.StarterParameters.PACKAGE;
import static com.flowlogix.starter.common.StarterParameters.PACKAGING_TYPE;
import static com.flowlogix.starter.common.StarterParameters.PACKAGING_TYPES;

/**
 * The generator's parameters as command line options: one for each property the archetype declares,
 * so that a new property becomes an option without a change here.
 */
@ApplicationScoped
class GeneratorOptions {
    /// Flags that stand for a value of a parameter, such as `--war` for `--packagingType=war`
    private static final Map<String, List<String>> ALIASES = Map.of(
            PACKAGING_TYPE, PACKAGING_TYPES,
            BASE_TYPE, List.of("base", "infra", "quarkus"));
    private final Map<String, OptionSpec> options = new LinkedHashMap<>();
    private final Map<String, Map<String, OptionSpec>> aliases = new LinkedHashMap<>();

    /// From the 256-color palette, because the named colors vary by terminal: yellow, the picocli default for options,
    /// can be brown, and blue can be too dark for a dark background
    private enum Color {
        BLUE("33"), GREEN("71"), ORANGE("208"), RED("196");

        final IStyle style;

        Color(String paletteIndex) {
            style = Style.fg(paletteIndex);
        }
    }

    @Produces
    CommandLine commandLine(PicocliCommandLineFactory factory) {
        // defaults are only shown, so that an omitted option is left to the server, like the archetype properties
        add(GROUP, OptionSpec.builder("-g", "--" + GROUP).paramLabel("<id>")
                .description("Maven groupId (default: %s)".formatted(DEFAULT_GROUP)));
        add(ARTIFACT, OptionSpec.builder("-a", "--" + ARTIFACT).paramLabel("<id>")
                .description("Maven artifactId and project directory name (default: %s)"
                        .formatted(DEFAULT_ARTIFACT)));
        add(PACKAGE, OptionSpec.builder("-p", "--" + PACKAGE).paramLabel("<package>")
                .description("Base Java package (default: <group>.<artifact>)"));
        add(ARCHETYPE_VERSION, archetypeVersion(null));
        ArchetypeMetadata.bundled().properties().forEach(property -> options.put(property.key(),
                option(ParameterDescriptor.of(property, StarterParameters.defaultValue(property)), null).build()));

        CommandLine commandLine = factory.create();
        commandLine.setColorScheme(new ColorScheme.Builder(Ansi.AUTO).commands(Style.bold)
                .options(Style.bold, Color.BLUE.style).parameters(Style.bold, Color.BLUE.style)
                .optionParams(Color.GREEN.style)
                .errors(Style.bold, Color.RED.style).stackTraces(Style.italic).build());
        commandLine.setOptionsCaseInsensitive(true);
        options.values().forEach(commandLine.getCommandSpec()::addOption);
        ALIASES.forEach((parameter, values) -> values.forEach(value -> {
            var alias = OptionSpec.builder("--" + value).type(boolean.class)
                    .description("Same as --" + parameter + "=" + value).build();
            aliases.computeIfAbsent(parameter, _ -> new LinkedHashMap<>()).put(value, alias);
            commandLine.getCommandSpec().addOption(alias);
        }));
        var execution = commandLine.getExecutionStrategy();
        // options the server added since this build are not known yet, see withServerParameters
        commandLine.setUnmatchedArgumentsAllowed(true);
        commandLine.setExecutionStrategy(result -> {
            StarterCli command = commandLine.getCommand();
            return result.isUsageHelpRequested() && command.json ? printHelpAsJson(commandLine, command)
                    : execution.execute(withServerParameters(commandLine, result));
        });
        return commandLine;
    }

    /**
     * The options given on the command line, under the generator's parameter names.
     * Omitted archetype properties are resolved by the server.
     */
    Map<String, String> parameters() {
        var parameters = new LinkedHashMap<String, String>();
        options.forEach((name, option) -> {
            String value = Objects.toString(option.getValue(), null);
            if (value != null) {
                parameters.put(name, value);
            }
        });
        aliases.forEach((parameter, flags) -> {
            var requested = flags.entrySet().stream()
                    .filter(alias -> Boolean.TRUE.equals(alias.getValue().getValue())).map(Map.Entry::getKey).toList();
            if (requested.size() > 1 || !requested.isEmpty() && parameters.containsKey(parameter)) {
                throw new CommandLine.ParameterException(flags.values().iterator().next().command().commandLine(),
                        flags.keySet().stream().map(name -> "--" + name).collect(Collectors.joining(", "))
                                + " and --" + parameter + " are mutually exclusive");
            }
            requested.forEach(value -> parameters.put(parameter, value));
        });
        return parameters;
    }

    String value(String parameter) {
        return Objects.toString(options.get(parameter).getValue(), null);
    }

    /**
     * The artifact the generator names the project after, including when it is left to the server.
     */
    String artifact() {
        return Objects.requireNonNullElse(value(ARTIFACT), DEFAULT_ARTIFACT);
    }

    /// The version of the archetype, with the one the server uses for LATEST as its default, once that is known
    private static OptionSpec.Builder archetypeVersion(String shownDefault) {
        return OptionSpec.builder("--" + ARCHETYPE_VERSION).paramLabel("<version>")
                .description("Version of the starter archetype" + (shownDefault == null ? ""
                        : " (default: %s)".formatted(shownDefault)));
    }

    private static OptionSpec.Builder option(ParameterDescriptor parameter, String shownDefault) {
        var option = OptionSpec.builder("--" + StarterParameters.optionName(parameter.key()))
                .type(parameter.flag() ? Boolean.class : String.class).description(description(parameter, shownDefault));
        return parameter.flag() ? option.arity("0..1").fallbackValue(Boolean.TRUE.toString())
                .paramLabel("<true|false>") : option.paramLabel("<value>");
    }

    /**
     * Offers the parameters this version of the server supports, which can differ from the ones built into the CLI.
     * They are needed to show the server's defaults in the help, and to recognize options this CLI does not know.
     */
    private ParseResult withServerParameters(CommandLine commandLine, ParseResult result) {
        boolean help = result.isUsageHelpRequested();
        if (!help && result.unmatched().isEmpty()) {
            return result;
        }
        if (help && isArchetypeVersionSelected()) {
            warn(commandLine, "defaults omitted for an explicitly selected archetype version.");
            return result;
        }
        URI endpoint = endpoint(commandLine.getCommand());
        try {
            addServerParameters(commandLine.getCommandSpec(), new GeneratorClient(endpoint).parameters());
        } catch (GeneratorException e) {
            warn(commandLine, "server parameters unavailable at " + endpoint
                    + DownloadRequest.PARAMETERS_PATH + "; using the options built into this version: " + e.getMessage());
        }
        if (help) {
            return result;
        }
        // whatever is still unknown now is a mistake
        commandLine.setUnmatchedArgumentsAllowed(false);
        return commandLine.parseArgs(result.originalArgs().toArray(String[]::new));
    }

    /**
     * The generator's options and their defaults. Fails if the defaults are not known,
     * because a program could not tell that from an option without one.
     */
    private int printHelpAsJson(CommandLine commandLine, StarterCli command) {
        if (isArchetypeVersionSelected()) {
            error(commandLine, "The defaults of an explicitly selected archetype version are not available.");
            return 1;
        }
        var help = new LinkedHashMap<String, HelpOption>();
        help.put(GROUP, new HelpOption(DEFAULT_GROUP, null, null));
        help.put(ARTIFACT, new HelpOption(DEFAULT_ARTIFACT, null, null));
        help.put(PACKAGE, new HelpOption(null, null, null));
        help.put(ARCHETYPE_VERSION, new HelpOption(null, null, null));
        try {
            new GeneratorClient(endpoint(command)).parameters().forEach(parameter ->
                    help.put(StarterParameters.optionName(parameter.key()), new HelpOption(parameter.defaultValue(),
                            parameter.validationRegex(), parameter.flag() ? true : null)));
        } catch (GeneratorException e) {
            error(commandLine, e.getMessage());
            return 1;
        }
        commandLine.getOut().println(command.jsonb.toJson(help));
        return 0;
    }

    static void error(CommandLine commandLine, String message) {
        commandLine.getErr().println(commandLine.getColorScheme().errorText(message));
    }

    private static void warn(CommandLine commandLine, String message) {
        commandLine.getErr().println(commandLine.getColorScheme().apply("Warning: " + message,
                List.of(Style.bold, Color.ORANGE.style)));
    }

    private boolean isArchetypeVersionSelected() {
        return value(ARCHETYPE_VERSION) != null && !LATEST.equals(value(ARCHETYPE_VERSION));
    }

    private static URI endpoint(StarterCli command) {
        return URI.create(DownloadRequest.apiEndpoint(command.generatorUrl.toString()));
    }

    private void addServerParameters(CommandSpec spec, List<ParameterDescriptor> parameters) {
        for (ParameterDescriptor parameter : parameters) {
            var previous = options.get(parameter.key());
            var option = ARCHETYPE_VERSION.equals(parameter.key())
                    ? archetypeVersion(parameter.defaultValue()).type(String.class).build()
                    : option(parameter, parameter.defaultValue()).build();
            if (previous != null) {
                spec.remove(previous);
            }
            spec.addOption(option);
            options.put(parameter.key(), option);
        }
    }

    private static String description(ParameterDescriptor parameter, String defaultValue) {
        return Stream.of(defaultValue == null ? null : "default: " + defaultValue,
                        parameter.validationRegex() == null ? null : "must match " + parameter.validationRegex())
                .filter(Objects::nonNull).collect(Collectors.joining(", "));
    }

    private void add(String parameter, OptionSpec.Builder option) {
        options.put(parameter, option.type(String.class).build());
    }
}
