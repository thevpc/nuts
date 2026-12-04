package net.thevpc.nuts.runtime.standalone.workspace.cmd.settings.ndi;

import net.thevpc.nuts.artifact.*;
import net.thevpc.nuts.command.NSearch;
import net.thevpc.nuts.core.NConstants;

import net.thevpc.nuts.core.NStoreKey;
import net.thevpc.nuts.core.NWorkspace;
import net.thevpc.nuts.core.NWorkspaceBootConfig;
import net.thevpc.nuts.internal.rpi.NDependencyFilterRPI;
import net.thevpc.nuts.platform.NLauncherOptions;

import net.thevpc.nuts.platform.NStoreType;
import net.thevpc.nuts.io.NIOException;
import net.thevpc.nuts.io.NPath;
import net.thevpc.nuts.util.NAssert;
import net.thevpc.nuts.util.NBlankable;
import net.thevpc.nuts.util.NIllegalArgumentException;
import net.thevpc.nuts.text.NMsg;
import net.thevpc.nuts.util.NUnexpectedException;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Comparator;

public class NdiScriptOptions implements Cloneable {

    private String id;
    private boolean forceBoot;
    private boolean fetch;
    private boolean includeEnv;
    private boolean addNutsScript;
    //    private NutsEnvInfo env;
    private NLauncherOptions launcher = new NLauncherOptions();


    private String nutsVersion;

    private NId nutsApiId;
    private NPath nutsApiJarPath;
    private NPath nutsAppJarPath;
    private NWorkspaceBootConfig workspaceBootConfig;

    public NdiScriptOptions() {
    }

    public NLauncherOptions getLauncher() {
        return launcher;
    }

    public NdiScriptOptions setLauncher(NLauncherOptions launcher) {
        this.launcher = launcher;
        return this;
    }

    //    public NdiScriptOptions setEnv(NutsEnvInfo env) {
//        this.env = env;
//        return this;
//    }
//
//    public NutsEnvInfo getEnv() {
//        return env;
//    }
//
    public boolean isAddNutsScript() {
        return addNutsScript;
    }

    public NdiScriptOptions setAddNutsScript(boolean addNutsScript) {
        this.addNutsScript = addNutsScript;
        return this;
    }

    public String getId() {
        return id;
    }

    public NdiScriptOptions setId(String id) {
        this.id = id;
        return this;
    }

    public boolean isForceBoot() {
        return forceBoot;
    }

    public NdiScriptOptions setForceBoot(boolean forceBoot) {
        this.forceBoot = forceBoot;
        return this;
    }

    public boolean isFetch() {
        return fetch;
    }

    public NdiScriptOptions setFetch(boolean fetch) {
        this.fetch = fetch;
        return this;
    }

//    public List<String> getExecutorOptions() {
//        return executorOptions;
//    }
//
//    public NdiScriptOptions setExecutorOptions(List<String> executorOptions) {
//        this.executorOptions = executorOptions;
//        return this;
//    }


    public boolean isIncludeEnv() {
        return includeEnv;
    }

    public NdiScriptOptions setIncludeEnv(boolean includeEnv) {
        this.includeEnv = includeEnv;
        return this;
    }

    public NdiScriptOptions copy() {
        NdiScriptOptions c;
        try {
            c = (NdiScriptOptions) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new NUnexpectedException(NMsg.ofC("clone unsupported for %s",getClass()),e);
        }
        c.setLauncher(c.getLauncher() == null ? null : c.getLauncher().copy());
        return c;
    }

    public NPath resolveNutsApiJarPath() {
        if (nutsApiJarPath == null) {
            NId nid = resolveNutsApiId();
            if (getLauncher().switchWorkspaceLocation() == null) {
                try {
                    NDefinition apiDef = NSearch.of()
                            .addId(nid).dependencyFilter(NDependencyFilter.ofRunnable()).latest(true).getResultDefinitions().findFirst().get();
                    nutsApiJarPath = apiDef.content().orNull();
                } catch (Exception ex) {
                    // fall through to the local lib folder
                }
                if (nutsApiJarPath == null || !nutsApiJarPath.isRegularFile()) {
                    NPath p = NPath.of(NStoreKey.ofLib(nid));
                    if (p.isRegularFile()) {
                        nutsApiJarPath = p;
                    }
                }
            } else {
                NWorkspaceBootConfig bootConfig = loadSwitchWorkspaceLocationConfig(getLauncher().switchWorkspaceLocation());
                nutsApiJarPath = NPath.of(bootConfig.getStoreLocation(nid, NStoreType.LIB));
                NWorkspace.of().getDefaultIdFilename(nid);
            }
        }
        return nutsApiJarPath;
    }
    public NPath resolveNutsAppJarPath() {
        if (nutsAppJarPath == null) {
            NId nid = resolveNutsAppId();
            if (getLauncher().switchWorkspaceLocation() == null) {
                try {
                    NDefinition appDef = NSearch.of()
                            .addId(nid).dependencyFilter(NDependencyFilter.ofRunnable()).latest(true).getResultDefinitions().findFirst().get();
                    nutsAppJarPath = appDef.content().orNull();
                } catch (Exception ex) {
                    // fall through to the boot classpath / lib folder
                }
                if (nutsAppJarPath == null || !nutsAppJarPath.isRegularFile()) {
                    // The boot app jar is exactly what the current process was
                    // started with. This is the most reliable source on a clean
                    // or offline install where no repository search succeeds.
                    String cp = System.getProperty("java.class.path");
                    if (cp != null) {
                        for (String item : cp.split(File.pathSeparator)) {
                            if (!NBlankable.isBlank(item)
                                    && item.endsWith(".jar")
                                    && (item.contains("nuts-app-") || item.endsWith("nuts.jar"))) {
                                NPath p = NPath.of(item);
                                if (p.isRegularFile()) {
                                    nutsAppJarPath = p;
                                    break;
                                }
                            }
                        }
                    }
                }
                if (nutsAppJarPath == null || !nutsAppJarPath.isRegularFile()) {
                    NPath p = NPath.of(NStoreKey.ofLib(nid));
                    if (p.isRegularFile()) {
                        nutsAppJarPath = p;
                    }
                }
            } else {
                NWorkspaceBootConfig bootConfig = loadSwitchWorkspaceLocationConfig(getLauncher().switchWorkspaceLocation());
                nutsAppJarPath = NPath.of(bootConfig.getStoreLocation(nid, NStoreType.LIB));
                NWorkspace.of().getDefaultIdFilename(nid);
            }
        }
        return nutsAppJarPath;
    }

    public NPath resolveBinFolder() {
        return resolveNutsBinFolder().resolve("bin");
    }

    public NPath resolveIncFolder() {
        return resolveNutsBinFolder().resolve("inc");
    }

    public NPath resolveNutsBinFolder() {
        NWorkspaceBootConfig bootConfig = null;
        NId apiId = NWorkspace.of().apiId();
        if (getLauncher().switchWorkspaceLocation() != null) {
            bootConfig = loadSwitchWorkspaceLocationConfig(getLauncher().switchWorkspaceLocation());
            return NPath.of(
                    bootConfig.getStoreLocation(apiId, NStoreType.BIN)
            );
        } else {
            return NPath.of(NStoreKey.ofBin(apiId));
        }
    }

    public NPath resolveNutsApiBinFolder() {
        NWorkspaceBootConfig bootConfig = null;
        NId apiId = NWorkspace.of().apiId().builder().version(nutsVersion).build();
        apiId = NSearch.of().addId(apiId).latest(true).failFast(true)
                .distinct(true)
                .getResultDefinitions()
                .findSingleton().get().id();
        if (getLauncher().switchWorkspaceLocation() != null) {
            bootConfig = loadSwitchWorkspaceLocationConfig(getLauncher().switchWorkspaceLocation());
            return NPath.of(bootConfig.getStoreLocation(apiId, NStoreType.BIN));
        } else {
            return NPath.of(NStoreKey.ofBin(apiId));
        }
    }

    public NDefinition resolveNutsApiDef() {
        return NSearch.of(resolveNutsApiId())
                .dependencyFilter(NDependencyFilter.ofRunnable())
                .latest(true)
                .failFast(true)
                .distinct(true)
                .getResultDefinitions()
                .findSingleton().get();
    }

    /**
     * Same as {@link #resolveNutsApiDef()} but returns null instead of failing.
     * Launcher generation must not be skipped when the API descriptor cannot be
     * re-resolved (for example on a clean/offline install).
     */
    public NDefinition resolveNutsApiDefOrNull() {
        try {
            return resolveNutsApiDef();
        } catch (Exception ex) {
            return null;
        }
    }

    public NDescriptor resolveNutsApiDescriptorOrNull() {
        NDefinition definition = resolveNutsApiDefOrNull();
        return definition == null ? null : definition.descriptor();
    }

    public NId resolveNutsAppId() {
        NId r = resolveNutsApiId();
        return r.builder().artifactId(NConstants.Ids.NUTS_APP_ARTIFACT_ID).build();
    }

    public NId resolveNutsApiId() {
        if (nutsApiId == null) {
            NWorkspace workspace = NWorkspace.of();
            if (getLauncher().switchWorkspaceLocation() == null) {
                if (nutsVersion == null) {
                    nutsApiId = workspace.apiId();
                } else {
                    nutsApiId = NSearch.of().addId(
                                    workspace.apiId().builder().version(nutsVersion).build()
                            ).latest(true)
                            .distinct(true)
                            .getResultIds()
                            .findSingleton().get();
                }
            } else {
                NWorkspaceBootConfig bootConfig = loadSwitchWorkspaceLocationConfig(getLauncher().switchWorkspaceLocation());
                NVersion _latestVersion = null;
                try {
                    _latestVersion = Files.list(
                                    Paths.get(bootConfig.getStoreLocation(workspace.apiId(), NStoreType.CONF))
                                            .getParent())
                            .filter(
                                    f
                                            -> NVersion.get(f.getFileName().toString())
                                            .flatMap(v->v.getLongAt(0))
                                            .isPresent()
                                            && net.thevpc.nuts.runtime.standalone.util.CoreNConfigFiles.exists(f.resolve(NConstants.Files.API_BOOT_CONFIG_FILE_NAME))
                            ).map(
                                    f -> NVersion.get(f.getFileName().toString()).get()
                            ).max(Comparator.naturalOrder()).orElse(null);
                } catch (IOException e) {
                    throw new NIOException(e);
                }
                NAssert.requireNamedNonBlank(_latestVersion, "missing nuts-api version to link to");
                nutsApiId = workspace.apiId().builder().version(_latestVersion).build();
            }
        }
        return nutsApiId;
    }

    public NVersion getNutsApiVersion() {
        return resolveNutsApiId().version();
    }

    public Path getWorkspaceLocation() {
        if (getLauncher().switchWorkspaceLocation() != null) {
            NWorkspaceBootConfig bootConfig = loadSwitchWorkspaceLocationConfig(getLauncher().switchWorkspaceLocation());
            return Paths.get(bootConfig.effectiveWorkspace());
        } else {
            return NWorkspace.of().workspaceLocation().toPath().get();
        }
    }

    public NWorkspaceBootConfig loadSwitchWorkspaceLocationConfig(String switchWorkspaceLocation) {
        if (workspaceBootConfig == null) {
            workspaceBootConfig = NWorkspace.of().loadBootConfig(switchWorkspaceLocation, false, true);
            if (workspaceBootConfig == null) {
                throw new NIllegalArgumentException(NMsg.ofC("invalid workspace: %s", switchWorkspaceLocation));
            }
        }
        return workspaceBootConfig;
    }
}
