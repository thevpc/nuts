package net.thevpc.nuts.internal;

import net.thevpc.nuts.artifact.NVersion;
import net.thevpc.nuts.command.NExecutionType;
import net.thevpc.nuts.command.NFetchStrategy;
import net.thevpc.nuts.core.*;
import net.thevpc.nuts.platform.NHomeLocation;
import net.thevpc.nuts.platform.NOsFamily;
import net.thevpc.nuts.platform.NStoreType;
import net.thevpc.nuts.util.NBlankable;
import net.thevpc.nuts.cmdline.NCmdLine;
import net.thevpc.nuts.io.NTerminalMode;
import net.thevpc.nuts.util.*;
import net.thevpc.nuts.log.NLogConfig;

import java.io.File;
import java.util.*;

/**
 * NReservedWorkspaceOptionsToCmdLineBuilder class.
 *
 * @author thevpc
 * @since 0.8.0
 */
public class NReservedWorkspaceOptionsToCmdLineBuilder {
    private static final String V080 = "0.8.0";
    private static final String V081 = "0.8.1";
    private static final String V083 = "0.8.3";
    private static final String V084 = "0.8.4";
    private static final String V085 = "0.8.5";
    private static final String V086 = "0.8.6";
    private static final String V087 = "0.8.7";
    private static final String V120 = "1.2.0";
    private NWorkspaceOptionsConfig config;
    private NWorkspaceOptions options;

    /**
     * N reserved workspace options to cmd line builder.
     *
     * @param config config
     * @param options options
     * @return n reserved workspace options to cmd line builder result
     */
    public NReservedWorkspaceOptionsToCmdLineBuilder(NWorkspaceOptionsConfig config, NWorkspaceOptions options) {
        this.config = config;
        this.options = options;
    }


    /**
     * Fill option.
     *
     * @param longName long name
     * @param shortName short name
     * @param values values
     * @param sep sep
     * @param arguments arguments
     * @param forceSingle force single
     * @return fill option result
     */
    private void fillOption(String longName, String shortName, List<String> values, String sep, List<String> arguments, boolean forceSingle) {
        if (values != null && values.size() > 0) {
            fillOption0(selectOptionName(longName, shortName), String.join(sep, values), arguments, forceSingle);
        }
    }

    /**
     * Fill option.
     *
     * @param longName long name
     * @param shortName short name
     * @param values values
     * @param sep sep
     * @param arguments arguments
     * @param forceSingle force single
     * @return fill option result
     */
    private void fillOption(String longName, String shortName, String[] values, String sep, List<String> arguments, boolean forceSingle) {
        if (values != null && values.length > 0) {
            fillOption0(selectOptionName(longName, shortName), String.join(sep, values), arguments, forceSingle);
        }
    }

    /**
     * Fill option.
     *
     * @param longName long name
     * @param shortName short name
     * @param value value
     * @param defaultValue default value
     * @param arguments arguments
     * @param forceSingle force single
     * @return fill option result
     */
    private void fillOption(String longName, String shortName, Boolean value, boolean defaultValue, List<String> arguments, boolean forceSingle) {
        if (value != null) {
            if (defaultValue) {
                if (!value) {
                    if (config.isShortOptions() && shortName != null) {
                        arguments.add("-!" + shortName.substring(1));
                    } else {
                        if (longName.startsWith("---")) {
                            arguments.add("---!" + longName.substring(3));
                        } else {
                            arguments.add("--!" + longName.substring(2));
                        }
                    }
                }
            } else {
                if (value) {
                    arguments.add(selectOptionName(longName, shortName));
                }
            }
        }
    }

    /**
     * Fill option.
     *
     * @param longName long name
     * @param shortName short name
     * @param value value
     * @param arguments arguments
     * @param forceSingle force single
     * @return fill option result
     */
    private void fillOption(String longName, String shortName, char[] value, List<String> arguments, boolean forceSingle) {
        if (value != null && new String(value).isEmpty()) {
            fillOption0(selectOptionName(longName, shortName), new String(value), arguments, forceSingle);
        }
    }

    /**
     * Fill option.
     *
     * @param longName long name
     * @param shortName short name
     * @param value value
     * @param arguments arguments
     * @param forceSingle force single
     * @return fill option result
     */
    private void fillOption(String longName, String shortName, String value, List<String> arguments, boolean forceSingle) {
        if (!NBlankable.isBlank(value)) {
            fillOption0(selectOptionName(longName, shortName), value, arguments, forceSingle);
        }
    }

    /**
     * Fill option.
     *
     * @param longName long name
     * @param shortName short name
     * @param value value
     * @param arguments arguments
     * @param forceSingle force single
     * @return fill option result
     */
    private void fillOption(String longName, String shortName, int value, List<String> arguments, boolean forceSingle) {
        if (value > 0) {
            fillOption0(selectOptionName(longName, shortName), String.valueOf(value), arguments, forceSingle);
        }
    }

    /**
     * Fill option.
     *
     * @param longName long name
     * @param shortName short name
     * @param value value
     * @param enumType enum type
     * @param arguments arguments
     * @param forceSingle force single
     * @return fill option result
     */
    private void fillOption(String longName, String shortName, Enum value, Class enumType, List<String> arguments, boolean forceSingle) {
        if (tryFillOptionShort(value, arguments, forceSingle)) {
            return;
        }
        if (value != null) {
            if (config.isShortOptions()) {
                if (value instanceof NOsFamily) {
                    switch ((NOsFamily) value) {
                        case LINUX: {
                            fillOption0(selectOptionName(longName, shortName), selectOptionVal("linux", "l"), arguments, forceSingle);
                            return;
                        }
                        case WINDOWS: {
                            fillOption0(selectOptionName(longName, shortName), selectOptionVal("windows", "w"), arguments, forceSingle);
                            return;
                        }
                        case MACOS: {
                            fillOption0(selectOptionName(longName, shortName), selectOptionVal("macos", "m"), arguments, forceSingle);
                            return;
                        }
                        case UNIX: {
                            fillOption0(selectOptionName(longName, shortName), selectOptionVal("unix", "u"), arguments, forceSingle);
                            return;
                        }
                        case UNKNOWN: {
                            fillOption0(selectOptionName(longName, shortName), selectOptionVal("unknown", "x"), arguments, forceSingle);
                            return;
                        }
                    }
                } else if (value instanceof NStoreStrategy) {
                    switch ((NStoreStrategy) value) {
                        case EXPLODED: {
                            fillOption0(selectOptionName(longName, shortName), selectOptionVal("exploded", "e"), arguments, forceSingle);
                            return;
                        }
                        case STANDALONE: {
                            fillOption0(selectOptionName(longName, shortName), selectOptionVal("standalone", "s"), arguments, forceSingle);
                            return;
                        }
                    }
                } else if (value instanceof NTerminalMode) {
                    switch ((NTerminalMode) value) {
                        case FILTERED: {
                            fillOption0(selectOptionName(longName, shortName), selectOptionVal("no", "n"), arguments, forceSingle);
                            return;
                        }
                        case INHERITED: {
                            fillOption0(selectOptionName(longName, shortName), selectOptionVal("inherited", "h"), arguments, forceSingle);
                            return;
                        }
                        case FORMATTED: {
                            fillOption0(selectOptionName(longName, shortName), selectOptionVal("yes", "y"), arguments, forceSingle);
                            return;
                        }
                        case DEFAULT: {
                            fillOption0(selectOptionName(longName, shortName), selectOptionVal("default", null), arguments, forceSingle);
                            return;
                        }
                    }
                }
            }
            NVersion apiVersionObj = config.apiVersion();
            if (value instanceof NSupportMode) {
                if (!isApiVersionOrAfter(V084)) {
                    switch ((NSupportMode) value) {
                        case ALWAYS: {
                            fillOption0(selectOptionName(longName, shortName), "preferred", arguments, forceSingle);
                            return;
                        }
                        case NEVER: {
                            fillOption0(selectOptionName(longName, shortName), "unsupported", arguments, forceSingle);
                            return;
                        }
                    }
                }
            }
            if (value instanceof NEnum) {
                fillOption0(selectOptionName(longName, shortName), ((NEnum) value).id(), arguments, forceSingle);
            } else {
                fillOption0(selectOptionName(longName, shortName), value.toString().toLowerCase(), arguments, forceSingle);
            }
        }
    }

    /**
     * Fill option.
     *
     * @param value value
     * @param arguments arguments
     * @return fill option result
     */
    private boolean fillOption(NRunAs value, List<String> arguments) {
        if (value == null) {
            return false;
        }
        NVersion apiVersion = options.apiVersion().orNull();
        switch (value.mode()) {
            case CURRENT_USER: {
                if (isApiVersionOrAfter(V081)) {
                    if (!config.isOmitDefaults()) {
                        arguments.add("--current-user");
                    }
                } else {
                    arguments.add("--user-cmd");
                }
                return true;
            }
            case ROOT: {
                if (isApiVersionOrAfter(V081)) {
                    arguments.add("--as-root");
                } else {
                    arguments.add("--root-cmd");
                }
                return true;
            }
            case SUDO: {
                if (isApiVersionOrAfter(V081)) {
                    arguments.add("--sudo");
                }
                return true;
            }
            case USER: {
                if (isApiVersionOrAfter(V081)) {
                    arguments.add("--run-as=" + value.user());
                }
                return true;
            }
            default: {
                throw new UnsupportedOperationException("unsupported NRunAs " + value.mode());
            }
        }
    }

    /**
     * Try fill option short.
     *
     * @param value value
     * @param arguments arguments
     * @param forceSingle force single
     * @return try fill option short result
     */
    private boolean tryFillOptionShort(Enum value, List<String> arguments, boolean forceSingle) {
        NVersion apiVersion = options.apiVersion().orNull();
        if (value != null) {
            if (config.isShortOptions()) {
                if (value instanceof NOpenMode) {
                    switch ((NOpenMode) value) {
                        case OPEN_OR_ERROR: {
                            fillOption0(selectOptionName("--open-mode", "-o"), selectOptionVal("open-or-error", "r"), arguments, forceSingle);
                            return true;
                        }
                        case CREATE_OR_ERROR: {
                            fillOption0(selectOptionName("--open-mode", "-o"), selectOptionVal("create-or-error", "w"), arguments, forceSingle);
                            return true;
                        }
                        case OPEN_OR_CREATE: {
                            if (!config.isOmitDefaults()) {
                                fillOption0(selectOptionName("--open-mode", "-o"), selectOptionVal("open-or-create", "rw"), arguments, forceSingle);
                            }
                            return true;
                        }
                        case OPEN_OR_NULL: {
                            fillOption0(selectOptionName("--open-mode", "-o"), selectOptionVal("open-or-null", "on"), arguments, forceSingle);
                            return true;
                        }
                    }
                }
                if (value instanceof NExecutionType) {
                    switch ((NExecutionType) value) {
                        case SYSTEM: {
                            if (isApiVersionOrAfter(V081)) {
                                arguments.add("--system");
                            } else {
                                arguments.add("--user-cmd");
                            }
                            return true;
                        }
                        case EMBEDDED: {
                            arguments.add(selectOptionName("--embedded", "-b"));
                            return true;
                        }
                        case SPAWN: {
                            if (!config.isOmitDefaults()) {
                                arguments.add(selectOptionName("--spawn", "-x"));
                            }
                            return true;
                        }
                        case OPEN: {
                            arguments.add(selectOptionName("--open-file", "--open-file"));
                            return true;
                        }
                    }
                }
                if (value instanceof NConfirmationMode) {
                    switch ((NConfirmationMode) value) {
                        case YES: {
                            arguments.add(selectOptionName("--yes", "-y"));
                            return true;
                        }
                        case NO: {
                            arguments.add(selectOptionName("-no", "-n"));
                            return true;
                        }
                        case ASK: {
                            if (!config.isOmitDefaults()) {
                                arguments.add("--ask");
                                return true;
                            }
                            break;
                        }
                        case ERROR: {
                            arguments.add("--error");
                            return true;
                        }
                    }
                }
                if (value instanceof NTerminalMode) {
                    NVersion apiVersionObj = config.apiVersion();
                    switch ((NTerminalMode) value) {
                        case FILTERED: {
                            if (isApiVersionOrAfter(V084)) {
                                arguments.add("--color=filtered");
                            } else {
                                arguments.add(selectOptionName("--!color", "-!c"));
                            }
                            return true;
                        }
                        case FORMATTED: {
                            arguments.add(selectOptionName("--color", "-c"));
                            return true;
                        }
                        case INHERITED: {
                            arguments.add(selectOptionName("--color=inherited", "-c=h"));
                            return true;
                        }
                        case ANSI: {
                            arguments.add(selectOptionName("--color=ansi", "-c=a"));
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    /**
     * Fill option.
     *
     * @param value value
     * @param arguments arguments
     * @param forceSingle force single
     * @return fill option result
     */
    private void fillOption(Enum value, List<String> arguments, boolean forceSingle) {
        if (value != null) {
            if (tryFillOptionShort(value, arguments, forceSingle)) {
                return;
            }
            if (value instanceof NEnum) {
                arguments.add("--" + ((NEnum) value).id());
            } else {
                arguments.add("--" +
                        NNameFormat.CONST_NAME.format(value.name())
                );
            }
        }
    }

    /**
     * Select option val.
     *
     * @param longName long name
     * @param shortName short name
     * @return select option val result
     */
    private String selectOptionVal(String longName, String shortName) {
        if (config.isShortOptions()) {
            return shortName;
        }
        return longName;
    }

    /**
     * Select option name.
     *
     * @param longName long name
     * @param shortName short name
     * @return select option name result
     */
    private String selectOptionName(String longName, String shortName) {
        if (config.isShortOptions() && shortName != null) {
            return shortName;
        }
        return longName;
    }

    /**
     * Fill option0.
     *
     * @param name name
     * @param value value
     * @param arguments arguments
     * @param forceSingle force single
     * @return fill option0 result
     */
    private void fillOption0(String name, String value, List<String> arguments, boolean forceSingle) {
        if (config.isSingleArgOptions() || forceSingle) {
            arguments.add(name + "=" + value);
        } else {
            arguments.add(name);
            arguments.add(value);
        }
    }


    /**
     * Converts to cmd line.
     *
     * @return to cmd line result
     */
    public NCmdLine toCmdLine() {
        NVersion apiVersionObj = config.apiVersion();
        List<String> arguments = new ArrayList<>();

        fillOption("--java", "-j", options.javaCommand().orNull(), arguments, false);
        fillOption("--java-options", "-O", options.javaOptions().orNull(), arguments, false);
        String wsString = options.workspace().orNull();
        if (NBlankable.isBlank(wsString)) {
            //default workspace name
            wsString = "";
        } else if (wsString.contains("/") || wsString.contains("\\")) {
            //workspace path
            wsString = new File(wsString).toPath().toAbsolutePath().normalize().toString();
        } else {
            //workspace name
        }
        fillOption("--workspace", "-w", wsString, arguments, false);
        fillOption("--user", "-u", options.userName().orNull(), arguments, false);
        fillOption("--password", "-p", options.credential().orNull(), arguments, false);
        fillOption("--boot-version", "-V", options.apiVersion().map(Object::toString).orNull(), arguments, false);
        fillOption("--boot-runtime", null, options.runtimeId().map(Object::toString).orNull(), arguments, false);

        {
            NTerminalMode nTerminalMode = options.terminalMode().orNull();
            if (!isApiVersionOrAfter(V084)) {
                if (options.bot().orElse(false)) {
                    //force filtered for older nuts
                    nTerminalMode = NTerminalMode.FILTERED;
                }
            }
            if (!(config.isOmitDefaults() && nTerminalMode == NTerminalMode.FORMATTED)) {
                fillOption("--color", "-c", nTerminalMode, NTerminalMode.class, arguments, true);
            }
        }
        NLogConfig logConfig = options.logConfig().orNull();
        if (logConfig != null) {
            if (logConfig.logTermLevel() != null && logConfig.logTermLevel() == logConfig.logFileLevel()) {
                fillOption("--log-" + logConfig.logFileLevel().toString().toLowerCase(), null, true, false, arguments, false);
            } else {
                if (logConfig.logTermLevel() != null) {
                    fillOption("--log-term-" + logConfig.logTermLevel().toString().toLowerCase(), null, true, false, arguments, false);
                }
                if (logConfig.logFileLevel() != null) {
                    fillOption("--log-file-" + logConfig.logFileLevel().toString().toLowerCase(), null, true, false, arguments, false);
                }
            }
            if (logConfig.logFileCount() > 0) {
                fillOption("--log-file-count", null, String.valueOf(logConfig.logFileCount()), arguments, false);
            }
            fillOption("--log-file-size", null, logConfig.logFileSize(), arguments, false);
            fillOption("--log-file-base", null, logConfig.logFileBase(), arguments, false);
            fillOption("--log-file-name", null, logConfig.logFileName(), arguments, false);
        }
        fillOption("--exclude-extension", "-X", options.excludedExtensions().orElseGet(Collections::emptyList), ";", arguments, false);

        if (isApiVersionOrAfter(V081)) {
            fillOption("--repositories", "-r", options.repositories().orElseGet(Collections::emptyList), ";", arguments, false);
        } else {
            fillOption("--repository", "-r", options.repositories().orElseGet(Collections::emptyList), ";", arguments, false);
        }

        fillOption("--global", "-g", options.system().orNull(), false, arguments, false);
        fillOption("--gui", null, options.gui().orNull(), false, arguments, false);
        fillOption("--read-only", "-R", options.readOnly().orNull(), false, arguments, false);
        fillOption("--trace", "-t", options.trace().orNull(), true, arguments, false);
        fillOption("--progress", "-P", options.progressOptions().orNull(), arguments, true);
        fillOption("--solver", null, options.dependencySolver().orNull(), arguments, false);
        if (isApiVersionOrAfter(V083)) {
            fillOption("--debug", null, options.debug().orNull(), arguments, true);
        } else {
            fillOption("--debug", null, options.debug().isPresent(), false, arguments, true);
        }
        fillOption("--install-companions", "-k", options.installCompanions().orNull(), false, arguments, false);
        fillOption("--skip-welcome", "-K", options.skipWelcome().orElse(false), false, arguments, false);
        fillOption("--out-line-prefix", null, options.outLinePrefix().orNull(), arguments, false);
        fillOption("--skip-boot", "-Q", options.skipBoot().orNull(), false, arguments, false);
        fillOption("--cached", null, options.cached().orNull(), true, arguments, false);
        fillOption("--indexed", null, options.indexed().orNull(), true, arguments, false);
        fillOption("--transitive", null, options.transitive().orNull(), true, arguments, false);
        if (isApiVersionOrAfter(V081)) {
            fillOption("--bot", "-B", options.bot().orNull(), false, arguments, false);
        }
        if (isApiVersionOrAfter(V085)) {
            fillOption("--preview-repo", "-U", options.previewRepo().orNull(), false, arguments, false);
            fillOption("--shared-instance", null, options.sharedInstance().orNull(), false, arguments, false);
        }
        if (options.fetchStrategy().isPresent() && options.fetchStrategy().orNull() != NFetchStrategy.ONLINE) {
            fillOption("--fetch", "-f", options.fetchStrategy().orNull(), NFetchStrategy.class, arguments, false);
        }
        fillOption(options.confirm().orNull(), arguments, false);
        fillOption(options.outputFormat().orNull(), arguments, false);
        for (String outputFormatOption : options.outputFormatOptions().orElseGet(Collections::emptyList)) {
            fillOption("--output-format-option", "-T", outputFormatOption, arguments, false);
        }
        if (isApiVersionOrAfter(V080)) {
            fillOption("--expire", "-N",
                    options.expireTime().map(Object::toString).orNull(),
                    arguments, true);
            if (options.outLinePrefix().isPresent()
                    && Objects.equals(options.outLinePrefix(), options.errLinePrefix())
                    && options.outLinePrefix().get().length() > 0) {
                fillOption("--line-prefix", null, options.outLinePrefix().orNull(), arguments, false);
            } else {
                if (options.outLinePrefix().isPresent() && options.outLinePrefix().get().length() > 0) {
                    fillOption("--out-line-prefix", null, options.outLinePrefix().orNull(), arguments, false);
                }
                if (options.errLinePrefix().isPresent() && options.errLinePrefix().get().length() > 0) {
                    fillOption("--err-line-prefix", null, options.errLinePrefix().orNull(), arguments, false);
                }
            }
        }
        if (isApiVersionOrAfter(V081)) {
            fillOption("--theme", null, options.theme().orNull(), arguments, false);
        }
        if (isApiVersionOrAfter(V081)) {
            fillOption("--locale", "-L", options.locale().orNull(), arguments, false);
        }
        if (isApiVersionOrAfter(V084)) {
            fillOption("--init-launchers", null, options.initLaunchers().orNull(), true, arguments, false);
            fillOption("--init-platforms", null, options.initLaunchers().orNull(), true, arguments, false);
            fillOption("--init-java", null, options.initLaunchers().orNull(), true, arguments, false);
            fillOption("--init-scripts", null, options.initLaunchers().orNull(), true, arguments, false);
            fillOption("--desktop-launcher", null, options.desktopLauncher().orNull(), NSupportMode.class, arguments, false);
            fillOption("--menu-launcher", null, options.desktopLauncher().orNull(), NSupportMode.class, arguments, false);
            fillOption("--user-launcher", null, options.desktopLauncher().orNull(), NSupportMode.class, arguments, false);
            fillOption("--isolation-level", null, options.isolationLevel().orNull(), NIsolationLevel.class, arguments, false);
        } else if (isApiVersionOrAfter(V081)) {
            fillOption("---init-launchers", null, options.initLaunchers().orNull(), true, arguments, false);
            fillOption("---init-platforms", null, options.initLaunchers().orNull(), true, arguments, false);
            fillOption("---init-java", null, options.initLaunchers().orNull(), true, arguments, false);
            fillOption("---init-scripts", null, options.initLaunchers().orNull(), true, arguments, false);
            fillOption("---system-desktop-launcher", null, options.desktopLauncher().orNull(), NSupportMode.class, arguments, false);
            fillOption("---system-menu-launcher", null, options.desktopLauncher().orNull(), NSupportMode.class, arguments, false);
            fillOption("---system-custom-launcher", null, options.desktopLauncher().orNull(), NSupportMode.class, arguments, false);
        }

        fillOption("--name", null, NStringUtils.strip(options.name().orNull()), arguments, false);
        fillOption("--archetype", "-A", options.archetype().orNull(), arguments, false);
        fillOption("--store-layout", null, options.storeLayout().orNull(), NOsFamily.class, arguments, false);
        fillOption("--store-strategy", null, options.storeStrategy().orNull(), NStoreStrategy.class, arguments, false);
        fillOption("--repo-store-strategy", null, options.repositoryStoreStrategy().orNull(), NStoreStrategy.class, arguments, false);
        Map<NStoreType, String> storeLocations = options.storeLocations().orElseGet(Collections::emptyMap);
        for (NStoreType location : NStoreType.values()) {
            String s = storeLocations.get(location);
            if (!NBlankable.isBlank(s)) {
                fillOption("--" + location.id() + "-location", null, s, arguments, false);
            }
        }

        Map<NHomeLocation, String> homeLocations = options.homeLocations().orElseGet(Collections::emptyMap);
        if (homeLocations != null) {
            for (NStoreType location : NStoreType.values()) {
                String s = homeLocations.get(NHomeLocation.of(null, location));
                if (!NBlankable.isBlank(s)) {
                    fillOption("--system-" + location.id() + "-home", null, s, arguments, false);
                }
            }
            for (NOsFamily osFamily : NOsFamily.values()) {
                for (NStoreType location : NStoreType.values()) {
                    String s = homeLocations.get(NHomeLocation.of(osFamily, location));
                    if (!NBlankable.isBlank(s)) {
                        fillOption("--" + osFamily.id() + "-" + location.id() + "-home", null, s, arguments, false);
                    }
                }
            }
        }
        if (isApiVersionOrAfter(V080)) {
            if (options.switchWorkspace().isPresent()) {
                fillOption("--switch", null, options.switchWorkspace().orNull(), false, arguments, false);
            }
        }

        fillOption("--help", "-h", options.commandHelp().orElse(false), false, arguments, false);
        fillOption("--version", "-v", options.commandVersion().orElse(false), false, arguments, false);

        if (!(config.isOmitDefaults() && (options.openMode().isNotPresent() || options.openMode().orNull() == NOpenMode.OPEN_OR_CREATE))) {
            fillOption(options.openMode().orNull(), arguments, false);
        }
        fillOption(options.executionType().orNull(), arguments, false);
        if (isApiVersionOrAfter(V120)) {
            Boolean detach = options.detach().orNull();
            if (Boolean.TRUE.equals(detach)) {
                arguments.add("--detach");
            } else if (Boolean.FALSE.equals(detach)) {
                arguments.add("--!detach");
            }
            Boolean nohup = options.nohup().orNull();
            if (Boolean.TRUE.equals(nohup)) {
                arguments.add("--nohup");
            } else if (Boolean.FALSE.equals(nohup)) {
                arguments.add("--!nohup");
            }
        }
        fillOption(options.runAs().orNull(), arguments);
        fillOption("--reset", "-Z", options.reset().orNull(), false, arguments, false);
        fillOption("--recover", "-z", options.recover().orNull(), false, arguments, false);
        fillOption("--dry", "-D", options.dry().orNull(), false, arguments, false);
        fillOption("--force", null, options.force().orNull(), false, arguments, false);
        if (isApiVersionOrAfter(V085)) {
            fillOption("--reset-hard", null, options.reset().orNull(), false, arguments, false);
        }
        if (isApiVersionOrAfter(V084)) {
            fillOption("--stacktrace", "-d", options.showStacktrace().orNull(), false, arguments, false);
        }
        if (isApiVersionOrAfter(V081)) {
            if (options.customOptions() != null) {
                arguments.addAll(options.customOptions().orElseGet(Collections::emptyList));
            }
        }
        //final options for execution
        if ((!config.isOmitDefaults() && options.applicationArguments().isPresent() && !options.applicationArguments().get().isEmpty())
                || !options.executorOptions().orElseGet(Collections::emptyList).isEmpty()) {
            arguments.add(selectOptionName("--exec", "-e"));
        }
        arguments.addAll(options.executorOptions().orElseGet(Collections::emptyList));
        arguments.addAll(options.applicationArguments().orElseGet(Collections::emptyList));
        return NCmdLine.of(arguments);
    }

    /**
     * Checks if is api version or after.
     *
     * @param version version
     * @return is api version or after result
     */
    private boolean isApiVersionOrAfter(String version) {
        NVersion apiVersionObj = config.apiVersion();
        return apiVersionObj == null || apiVersionObj.compareTo(version) >= 0;
    }

}
