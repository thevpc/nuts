/**
 * ====================================================================
 * Nuts : Network Updatable Things Service
 * (universal package manager)
 * <br>
 * is a new Open Source Package Manager to help install packages and libraries
 * for runtime execution. Nuts is the ultimate companion for maven (and other
 * build managers) as it helps installing all package dependencies at runtime.
 * Nuts is not tied to java and is a good choice to share shell scripts and
 * other 'things' . It's based on an extensible architecture to help supporting a
 * large range of sub managers / repositories.
 * <br>
 * <p>
 * Copyright [2020] [thevpc]
 * Licensed under the GNU LESSER GENERAL PUBLIC LICENSE Version 3 (the "License");
 * you may  not use this file except in compliance with the License. You may obtain
 * a copy of the License at https://www.gnu.org/licenses/lgpl-3.0.en.html
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND,
 * either express or implied. See the License for the specific language
 * governing permissions and limitations under the License.
 * <br> ====================================================================
 */
package net.thevpc.nuts.runtime.standalone.boot;

import net.thevpc.nuts.core.NBootOptions;
import net.thevpc.nuts.artifact.NId;
import net.thevpc.nuts.boot.NWorkspaceTerminalOptions;
import net.thevpc.nuts.cmdline.DefaultNArg;

import net.thevpc.nuts.core.NSession;
import net.thevpc.nuts.core.NWorkspace;
import net.thevpc.nuts.ext.NExtensions;
import net.thevpc.nuts.io.NPrintStream;
import net.thevpc.nuts.io.NSystemTerminal;
import net.thevpc.nuts.log.NMsgIntent;
import net.thevpc.nuts.runtime.optional.jansi.OptionalJansi;
import net.thevpc.nuts.io.NullNPrintStream;
import net.thevpc.nuts.runtime.standalone.io.terminal.*;
import net.thevpc.nuts.io.NullOutputStream;
import net.thevpc.nuts.runtime.standalone.session.DefaultNSession;
import net.thevpc.nuts.runtime.standalone.platform.CorePlatformUtils;
import net.thevpc.nuts.runtime.standalone.workspace.DefaultNWorkspace;
import net.thevpc.nuts.runtime.standalone.workspace.NativeImageHelper;
import net.thevpc.nuts.runtime.standalone.workspace.config.NWorkspaceModel;
import net.thevpc.nuts.spi.NDefaultTerminalSpec;
import net.thevpc.nuts.spi.base.NSystemTerminalBase;
import net.thevpc.nuts.spi.NTerminalSpec;
import net.thevpc.nuts.log.NLog;

import net.thevpc.nuts.text.NMsg;
import net.thevpc.nuts.util.*;
import net.thevpc.nuts.platform.NOsFamily;

import java.io.Console;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.file.Paths;
import java.util.*;

/**
 * @author thevpc
 */
public class DefaultNBootModel implements NBootModel {

    public NPrintStream nullOut;
    public OutputStream nullOutputStream;
    protected NWorkspace workspace;
    protected boolean firstBoot;
    protected boolean initializing;
    protected NBootOptions bOptions;
    protected NBootOptions effOptions;
    protected NSession bootSession;
    private Map<String, NLiteral> customBootOptions;
    private NWorkspaceTerminalOptions bootTerminal;
    private NLog LOG;
    private NSystemTerminalRef systemTerminal;
    private NWorkspaceModel workspaceModel;

    public DefaultNBootModel(NWorkspace workspace, NWorkspaceModel workspaceModel, NBootOptions bOption0, NLog LOG) {
        this.workspace = workspace;
        this.LOG = LOG;
        this.workspaceModel = workspaceModel;
        this.bOptions = bOption0.toReadOnly();
        this.effOptions = bOption0.toReadOnly();
        this.bootSession = new DefaultNSession(workspace, null)
                .copyFrom(effOptions);
    }

    public void init() {
        this.initializing = true;
        NativeImageHelper.prepare();
        this.bootTerminal = detectAnsiTerminalSupport(effOptions, true, ((DefaultNWorkspace) workspace).getModel().LOG);
        workspaceModel.uuid = effOptions.uuid().orNull();
        String wsp = effOptions.workspace().orNull();
        try {
            workspaceModel.name = NBlankable.isBlank(wsp) ? null : Paths.get(wsp).getFileName().toString();
        }catch (Exception e){
            //just ignore
        }
        DefaultSystemTerminal sys = new DefaultSystemTerminal(new DefaultNSystemTerminalBaseBoot(this));
        this.systemTerminal = new NSystemTerminalRef(NutsSystemTerminal_of_NutsSystemTerminalBase(sys));
        this.bootSession.terminal(new DefaultNTerminalFromSystem(this.systemTerminal));
        this.nullOut = NullNPrintStream.INSTANCE;
        this.nullOutputStream = NullOutputStream.INSTANCE;
    }

    public static NWorkspaceTerminalOptions detectAnsiTerminalSupport(NBootOptions bOption, boolean boot, NLog log) {
        NOsFamily os = NOsFamily.current();
        LinkedHashSet<String> flags = new LinkedHashSet<>();
        boolean tty = false;
        boolean customOut = false;
        boolean customErr = false;
        boolean customIn = false;
//        if (/*!boot &&*/ CoreAnsiTermHelper.isXTerm(session)) {
//            flags.add("tty");
//            tty = true;
//        }
        InputStream stdIn = System.in;
        PrintStream stdOut = System.out;
        PrintStream stdErr = System.err;
        if (bOption.stdin().isPresent() && bOption.stdin().get() != System.in) {
            stdIn = bOption.stdin().orNull();
            flags.add("customIn");
            customIn = true;
        }
        if (bOption.stdout().isPresent() && bOption.stdout().get() != System.out) {
            stdOut = bOption.stdout().orNull();
            flags.add("customOut");
            customOut = true;
        }
        if (bOption.stderr().isPresent() && bOption.stderr().get() != System.err) {
            stdErr = bOption.stderr().orNull();
            flags.add("customErr");
            customErr = true;
        }
        Console console0 = System.console();
        if (console0 != null) {
            flags.add("console");
        }
        if (!customOut) {
            if(System.getenv("TERM")!=null && !"dumb".equalsIgnoreCase(System.getenv("TERM"))){
                flags.add("tty");
                tty = true;
            }else if (console0 != null) {
                flags.add("tty");
                tty = true;
            } else {
                if (OptionalJansi.isAvailable()) {
                    if (OptionalJansi.isatty(1)) {
                        flags.add("tty");
                        tty = true;
                    }
                }
            }
        }
        boolean supportsAnsi = false;
        boolean acceptAnsi = false;
        boolean denyAnsi = false;
        boolean noColor = System.getenv("NO_COLOR") != null;
        if(noColor){
            denyAnsi = true;
        }
        if (bOption.terminalMode().isPresent()) {
            switch (bOption.terminalMode().get()) {
                case FORMATTED:
                case ANSI: {
                    acceptAnsi = true;
                    break;
                }
                case FILTERED: {
                    denyAnsi = true;
                    break;
                }
            }
        }
        switch (os) {
            case LINUX:
            case MACOS:
            case UNIX: {
                if (tty) {
                    supportsAnsi = true;
                }
                break;
            }
            case WINDOWS: {
                if (CorePlatformUtils.IS_CYGWIN || CorePlatformUtils.IS_MINGW_XTERM) {
                    if (CorePlatformUtils.IS_CYGWIN) {
                        if (tty) {
                            supportsAnsi = true;
                        }
                        flags.add("cygwin");
                    }
                    if (CorePlatformUtils.IS_MINGW_XTERM) {
                        if (tty) {
                            supportsAnsi = true;
                        }
                        flags.add("mingw");
                    }
                }
                break;
            }
        }
        if (!denyAnsi) {
            OptionalJansi.fillAnsiFlags(flags);
            if (!flags.contains("ansi") && !flags.contains("raw")) {
                if (supportsAnsi) {
                    flags.add("ansi");
                } else {
                    flags.add("raw");
                }
            }
        } else {
            if (!flags.contains("ansi") && !flags.contains("raw")) {
                flags.add("raw");
            }
        }
        return new NWorkspaceTerminalOptions(stdIn, stdOut, stdErr, flags.toArray(new String[0]));
    }

//    private static String ansiFlag(boolean defaultValue, NWorkspaceOptions bOption) {
//        if (bOption.getTerminalMode().isPresent()) {
//            switch (bOption.getTerminalMode().get()) {
//                case FORMATTED:
//                case ANSI:
//                    return "ansi";
//                case FILTERED:
//                    return "raw";
//                case INHERITED:
//                    return defaultValue ? "ansi" : "raw";
//            }
//        }
//        return defaultValue ? "ansi" : "raw";
//    }

    public void onInitializeWorkspace() {
        this.bootTerminal = detectAnsiTerminalSupport(effOptions, false, LOG);
    }

    public void setSystemTerminal(NSystemTerminalBase terminal) {
        this.systemTerminal.setBase(terminal);
    }

    public NSystemTerminal createSystemTerminal(NTerminalSpec spec) {
        NSystemTerminalBase termb = NExtensions.of()
                .createSupported(NSystemTerminalBase.class, spec).get();
        return NutsSystemTerminal_of_NutsSystemTerminalBase(termb);
    }

    /**
     * re-resolves the best system terminal base among the loaded extensions and
     * installs it in the system terminal ref when its implementation differs from
     * the current one.
     *
     * @return true if the system terminal was replaced
     */
    public boolean reloadSystemTerminal() {
        NSystemTerminalBase termb = NExtensions.of()
                .createSupported(NSystemTerminalBase.class, new NDefaultTerminalSpec()).orNull();
        if (termb == null) {
            return false;
        }
        NSystemTerminalBase current = unwrapSystemTerminalBase(systemTerminal.base());
        if (current != null && current.getClass().equals(unwrapSystemTerminalBase(termb).getClass())) {
            return false;
        }
        setSystemTerminal(NutsSystemTerminal_of_NutsSystemTerminalBase(termb));
        return true;
    }

    private static NSystemTerminalBase unwrapSystemTerminalBase(NSystemTerminalBase t) {
        while (t instanceof AbstractSystemTerminalAdapter) {
            NSystemTerminalBase b = ((AbstractSystemTerminalAdapter) t).base();
            if (b == null || b == t) {
                break;
            }
            t = b;
        }
        return t;
    }

    protected NLog _LOG() {
        return NLog.of(DefaultNBootModel.class);
    }

    public void enableRichTerm() {
        NSystemTerminal st = getSystemTerminal();
        if (st.isAutoCompleteSupported()) {
            //that's ok
        } else {
            NId extId = NId.get("net.thevpc.nuts:nuts-term#" + workspace.apiVersion()).get();
            if (!NExtensions.of().isExcludedExtension(extId.toString(), NWorkspace.of().bootOptions().toWorkspaceOptions())) {
                NExtensions extensions = NExtensions.of();
                extensions.loadExtension(extId);
                NSystemTerminal systemTerminal = createSystemTerminal(
                        new NDefaultTerminalSpec()
                                .autoComplete(true)
                );
                setSystemTerminal(systemTerminal);
                if (getSystemTerminal().isAutoCompleteSupported()) {
                    _LOG()
                            .log(NMsg.ofP("enable rich terminal").asFine().withIntent(NMsgIntent.SUCCESS));
                } else {
                    _LOG()
                            .log(NMsg.ofP("unable to enable rich terminal").asFineFail());
                }
            } else {
                _LOG()
                        .log(NMsg.ofP("enableRichTerm discarded; nuts-term is excluded.").asFineAlert());
            }
        }
    }

    private NSystemTerminal NutsSystemTerminal_of_NutsSystemTerminalBase(NSystemTerminalBase terminal) {
        if (terminal == null) {
            throw new NIllegalArgumentException(NMsg.ofP("missing terminal"));
        }
        NSystemTerminal syst;
        if ((terminal instanceof NSystemTerminal)) {
            syst = (NSystemTerminal) terminal;
        } else {
            try {
                terminal.out();
                syst = new DefaultSystemTerminal(terminal);
                //NSessionUtils.setSession(syst, session);
            } catch (Exception ex) {
                _LOG()
                        .log(NMsg.ofC("unable to create system terminal : %s", ex).asFinestAlert());
                DefaultNSystemTerminalBase b = new DefaultNSystemTerminalBase();
                syst = new DefaultSystemTerminal(b);
                //NSessionUtils.setSession(syst, session);
            }
        }
        return syst;
    }

    public NBootOptions getBootEffectiveOptions() {
        return effOptions;
    }

    public NBootOptions getBootUserOptions() {
        return bOptions;
    }

    public NWorkspaceTerminalOptions getBootTerminal() {
        return bootTerminal;
    }

    @Override
    public boolean isInitializing() {
        return initializing;
    }

    public DefaultNBootModel setInitializing(boolean initializing) {
        this.initializing = initializing;
        return this;
    }

    public boolean isFirstBoot() {
        return firstBoot;
    }

    public DefaultNBootModel setFirstBoot(boolean firstBoot) {
        this.firstBoot = firstBoot;
        return this;
    }

    public NPrintStream nullPrintStream() {
        return nullOut;
        //return createPrintStream(NullOutputStream.INSTANCE, NutsTerminalMode.FILTERED, session);
    }

    public OutputStream nullOutputStream() {
        return nullOutputStream;
        //return createPrintStream(NullOutputStream.INSTANCE, NutsTerminalMode.FILTERED, session);
    }

    public NSystemTerminal getSystemTerminal() {
        return systemTerminal;
    }

    public NSession bootSession() {
        return bootSession;
    }

    public NWorkspace getWorkspace() {
        return workspace;
    }

    public NSession getBootSession() {
        return bootSession;
    }

    public NOptional<NLiteral> getCustomBootOption(String... names) {
        for (String name : names) {
            NLiteral r = getCustomBootOptions().get(name);
            if (r != null) {
                return NOptional.of(r);
            }
        }
        return NOptional.ofNamedEmpty("options " + Arrays.asList(names));
    }

    public NOptional<NLiteral> getCustomBootOption(String name) {
        NLiteral r = getCustomBootOptions().get(name);
        return NOptional.ofNamed(r, "option " + name);
    }

    public Map<String, NLiteral> getCustomBootOptions() {
        if (customBootOptions == null) {
            customBootOptions = new LinkedHashMap<>();
            List<String> properties = bOptions.customOptions().orNull();
            if (properties != null) {
                for (String property : properties) {
                    if (property != null) {
                        DefaultNArg a = new DefaultNArg(property);
                        if (a.isUncommented()) {
                            String key = a.getKey().asString().orElse("");
                            String v = a.getStringValue().orElse(null);
                            if (a.isEnabled()) {
                                this.customBootOptions.put(key, NLiteral.of(v));
                            } else if (NBlankable.isBlank(v)) {
                                this.customBootOptions.put(key, NLiteral.of(false));
                            } else {
                                NOptional<Boolean> b = NLiteral.of(v).asBoolean();
                                if (b.isPresent()) {
                                    this.customBootOptions.put(key, NLiteral.of(!b.get()));
                                } else {
                                    // this is a bad example,
                                    // ---!helpful=4
                                    // so wil propagate ! to the value
                                    this.customBootOptions.put(key, NLiteral.of("!" + v));
                                }
                            }
                        }
                    }
                }
            }
        }
        return customBootOptions;
    }

}
