package net.thevpc.nuts.runtime.standalone.boot;

import net.thevpc.nuts.boot.NBootCancelException;
import net.thevpc.nuts.boot.NBootException;
import net.thevpc.nuts.boot.NBootOptionsInfo;
import net.thevpc.nuts.boot.internal.util.NBootContext;
import net.thevpc.nuts.boot.internal.util.NBootLog;
import net.thevpc.nuts.boot.internal.util.NBootMsg;
import net.thevpc.nuts.boot.NBootHomeLocation;
import net.thevpc.nuts.core.NStoreStrategy;
import net.thevpc.nuts.platform.NHomeLocation;
import net.thevpc.nuts.platform.NOsFamily;
import net.thevpc.nuts.platform.NPlatformHome;
import net.thevpc.nuts.platform.NStoreType;
import net.thevpc.nuts.boot.internal.util.NBootUtils;
import net.thevpc.nuts.runtime.standalone.workspace.config.compat.NBootBootConfigLoader;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Scanner;
import java.util.function.Supplier;
import java.util.logging.Level;

import static net.thevpc.nuts.boot.internal.util.NBootUtils.*;

final class NRuntimeWorkspaceMaintenance {
    private NRuntimeWorkspaceMaintenance() {
    }

    static NBootOptionsInfo prepare(NBootOptionsInfo request) {
        NBootOptionsInfo options = request.copy();
        boolean hardReset = Boolean.TRUE.equals(options.resetHard());
        boolean reset = Boolean.TRUE.equals(options.reset());
        boolean recover = Boolean.TRUE.equals(options.recover());
        boolean maintenance = hardReset || reset || recover;
        NBootOptionsInfo stored = null;
        if (options.workspace() != null) {
            stored = resolveLegacyWorkspace(options);
        }
        options.name(NBootUtils.firstNonBlank(request.name(), stored == null ? null : stored.name(),
                NBootUtils.resolveValidWorkspaceName(options.workspace())));
        applyStoreDefaults(options);
        if (maintenance && !Boolean.TRUE.equals(options.dry())) {
            Scanner input = new Scanner(options.stdin() == null ? System.in : options.stdin());
            if (hardReset) {
                resolveStores(options, options);
                if (stored != null) {
                    resolveStores(stored, options);
                }
                deleteStoreLocationsHard(stored, options, input::nextLine);
                NBootUtils.ndiUndo();
            } else if (options.workspace() != null && !(reset && NBootUtils.sameEnum(options.isolationLevel(), "SANDBOX"))) {
                NBootOptionsInfo locations = stored == null ? options.copy() : stored;
                resolveStores(locations, options);
                deleteStoreLocations(locations, options, reset,
                        reset ? NStoreType.values() : new NStoreType[]{NStoreType.CACHE, NStoreType.TEMP}, input::nextLine);
                if (reset) {
                    resetSysRc(locations, options);
                }
            }
        }
        if (maintenance && NBootUtils.isEmptyList(options.applicationArguments())
                && NBootUtils.firstNonNull(options.skipBoot(), hardReset)) {
            throw new NBootException(NBootMsg.ofPlain(""), 0);
        }
        if (stored != null && !reset && !hardReset) {
            options.storeStrategy(NBootUtils.firstNonNull(request.storeStrategy(), stored.storeStrategy(), options.storeStrategy()));
            options.repositoryStoreStrategy(NBootUtils.firstNonNull(request.repositoryStoreStrategy(), stored.repositoryStoreStrategy(), options.repositoryStoreStrategy()));
            options.storeLayout(NBootUtils.firstNonNull(request.storeLayout(), stored.storeLayout()));
            options.storeLocations(mergeLocations(stored.storeLocations(), request.storeLocations()));
            options.homeLocations(mergeLocations(stored.homeLocations(), request.homeLocations()));
        }
        resolveStores(options, options);
        return options;
    }

    /**
     * A reset re-creates the workspace at the same location. If the user's
     * shell startup files (~/.bashrc, ~/.profile, ...) point to this workspace,
     * keep it reachable: the sections are refreshed when the new workspace
     * installs its launchers (unless '--!switch' is requested, in which case they
     * are removed). Sections pointing to other workspaces are never touched.
     */
    private static void resetSysRc(NBootOptionsInfo locations, NBootOptionsInfo options) {
        List<String> owned = new ArrayList<>();
        if (!NBootUtils.isBlank(locations.workspace())) {
            owned.add(withTrailingSeparator(locations.workspace()));
        }
        for (String path : nonNullMap(locations.storeLocations()).values()) {
            if (!NBootUtils.isBlank(path)) {
                owned.add(withTrailingSeparator(path));
            }
        }
        if (!NBootUtils.ndiSysRcSections(owned, false)) {
            return;
        }
        if (Boolean.FALSE.equals(options.switchWorkspace())) {
            NBootUtils.ndiSysRcSections(owned, true);
        } else if (options.switchWorkspace() == null) {
            options.switchWorkspace(true);
        }
    }

    private static String withTrailingSeparator(String path) {
        String p = Paths.get(path).toAbsolutePath().normalize().toString();
        return p.endsWith(java.io.File.separator) ? p : p + java.io.File.separator;
    }

    private static void applyStoreDefaults(NBootOptionsInfo options) {
        if (NBootUtils.sameEnum(options.isolationLevel(), "SANDBOX") || NBootUtils.sameEnum(options.isolationLevel(), "MEMORY")) {
            options.storeStrategy("STANDALONE").repositoryStoreStrategy("EXPLODED");
        } else {
            if (options.storeStrategy() == null) {
                NPlatformHome home = NPlatformHome.of(Boolean.TRUE.equals(options.system()));
                Path defaultRoot = Paths.get(home.getWorkspaceLocation("default-workspace")).toAbsolutePath().getParent();
                Path workspace = Paths.get(options.workspace()).toAbsolutePath().normalize();
                options.storeStrategy(defaultRoot.equals(workspace.getParent()) ? "EXPLODED" : "STANDALONE");
            }
            if (options.repositoryStoreStrategy() == null) {
                options.repositoryStoreStrategy("EXPLODED");
            }
        }
    }

    private static <K> Map<K, String> mergeLocations(Map<K, String> stored, Map<K, String> overrides) {
        Map<K, String> result = new LinkedHashMap<>(NBootUtils.nonNullMap(stored));
        result.putAll(NBootUtils.nonNullMap(overrides));
        return result;
    }

    private static NBootOptionsInfo resolveLegacyWorkspace(NBootOptionsInfo options) {
        for (int depth = 0; depth < 36; depth++) {
            NBootOptionsInfo stored = NBootBootConfigLoader.loadBootConfig(options.workspace());
            if (stored == null) {
                return null;
            }
            String next = stored.workspace();
            if (NBootUtils.isBlank(next)) {
                return stored.workspace(options.workspace());
            }
            options.workspace(NBootUtils.isValidWorkspaceName(next)
                    ? NPlatformHome.of(Boolean.TRUE.equals(options.system())).getWorkspaceLocation(next)
                    : NBootUtils.getAbsolutePath(next));
        }
        throw new NBootException(NBootMsg.ofPlain("cyclic workspace resolution"));
    }

    private static void resolveStores(NBootOptionsInfo locations, NBootOptionsInfo request) {
        NOsFamily layout = NOsFamily.parse(firstNonNull(locations.storeLayout(), request.storeLayout())).orNull();
        NPlatformHome home = NPlatformHome.of(layout, Boolean.TRUE.equals(request.system()));
        Map<NStoreType, String> stores = new LinkedHashMap<>();
        nonNullMap(locations.storeLocations()).forEach((type, path) -> stores.put(NStoreType.parse(type).get(), path));
        Map<NHomeLocation, String> homes = new LinkedHashMap<>();
        for (Map.Entry<NBootHomeLocation, String> entry : nonNullMap(locations.homeLocations()).entrySet()) {
            NBootHomeLocation key = entry.getKey();
            homes.put(NHomeLocation.of(NOsFamily.parse(key.osFamily()).orNull(),
                    NStoreType.parse(key.storeLocation()).orNull()), entry.getValue());
        }
        NStoreStrategy strategy = NStoreStrategy.parse(firstNonNull(locations.storeStrategy(), request.storeStrategy())).orNull();
        Map<NStoreType, String> paths = home.buildLocations(strategy, stores, homes, locations.workspace());
        if (new HashSet<>(paths.values()).size() != paths.size()) {
            throw new NBootException(NBootMsg.ofC("workspace stores must have distinct locations: %s", paths));
        }
        Map<String, String> resolved = new LinkedHashMap<>();
        paths.forEach((type, path) -> resolved.put(type.id(), path));
        locations.storeLocations(resolved);
    }

    private static NPlatformHome platformHome(NBootOptionsInfo options) {
        return NPlatformHome.of(NOsFamily.parse(options.storeLayout()).orNull(), Boolean.TRUE.equals(options.system()));
    }

    private static String getStoreLocationPath(NBootOptionsInfo bOptions, NStoreType storeType) {
        Map<String, String> storeLocations = bOptions.storeLocations();
        if (storeLocations != null) {
            return storeLocations.get(storeType.id());
        }
        return null;
    }

    /**
     * @param includeRoot       true if include root
     * @param stores workspace stores to remove
     * @param readline readline
     */
    private static long deleteStoreLocations(NBootOptionsInfo lastBootOptions, NBootOptionsInfo o, boolean includeRoot,
                                            NStoreType[] stores, Supplier<String> readline) {
        if (lastBootOptions == null) {
            return 0;
        }
        String confirm = _confirm(o);
        if (sameEnum(confirm, "ASK")
                && !sameEnum(enumId(firstNonNull(o.outputFormat(), "PLAIN")), "PLAIN")) {
            throw new NBootException(
                    NBootMsg.ofPlain("unable to switch to interactive mode for non plain text output format. "
                            + "You need to provide default response (-y|-n) for resetting/recovering workspace. "
                            + "You was asked to confirm deleting folders as part as recover/reset option."), 255);
        }
        NBootLog log = NBootContext.log();
        log.with().level(Level.FINEST).verbAlert().log(NBootMsg.ofC("delete workspace location(s) at : %s",
                lastBootOptions.workspace()
        ));
        boolean force = false;
        switch (confirm) {
            case "ASK": {
                break;
            }
            case "YES": {
                force = true;
                break;
            }
            case "NO":
            case "ERROR": {
                log.with().level(Level.WARNING).verbAlert().log(NBootMsg.ofPlain("reset cancelled (applied '--no' argument)"));
                throw new NBootCancelException();
            }
        }
        List<Path> folders = new ArrayList<>();
        if (includeRoot) {
            folders.add(Paths.get(lastBootOptions.workspace()));
        }
        NPlatformHome home = platformHome(o);
        for (NStoreType type : stores) {
            String path = getStoreLocationPath(lastBootOptions, type);
            folders.add(Paths.get(path == null ? home.getStore(type) : path));
        }

        NBootOptionsInfo optionsCopy = o.copy();
        if (firstNonNull(optionsCopy.bot(), false) || !isGraphicalDesktopEnvironment()) {
            optionsCopy.gui(false);
        }
        return deleteAndConfirmAll(folders.toArray(new Path[0]), force,
                "ATTENTION ! You are about to delete nuts workspace files."
                , optionsCopy, readline);
    }

    private static String _confirm(NBootOptionsInfo o) {
        return enumName(firstNonNull(o.confirm(), "ASK"));
    }

    /**
     * @param readline
     */
    private static long deleteStoreLocationsHard(NBootOptionsInfo lastBootOptions, NBootOptionsInfo bOptions,
                                                Supplier<String> readline) {
        String confirm = _confirm(bOptions);
        if (sameEnum(confirm, "ASK")
                && !sameEnum(enumName(firstNonNull(bOptions.outputFormat(), "PLAIN")), "PLAIN")) {
            throw new NBootException(
                    NBootMsg.ofPlain("unable to switch to interactive mode for non plain text output format. "
                            + "You need to provide default response (-y|-n) for resetting/recovering workspace. "
                            + "You was asked to confirm deleting folders as part as recover/reset option."), 255);
        }
        NBootLog log = NBootContext.log();
        log.with().level(Level.FINEST).verbAlert().log(NBootMsg.ofC("hard reset nuts to remove all workspaces and all configuration files."));
        boolean force = false;
        switch (confirm) {
            case "ASK": {
                break;
            }
            case "YES": {
                force = true;
                break;
            }
            case "NO":
            case "ERROR": {
                log.with().level(Level.WARNING).verbAlert().log(NBootMsg.ofPlain("reset cancelled (applied '--no' argument)"));
                throw new NBootCancelException();
            }
        }
        LinkedHashSet<Path> folders = new LinkedHashSet<>();

        NPlatformHome home = platformHome(bOptions);
        folders.add(Paths.get(home.home()).resolve("ws"));
        for (NStoreType type : NStoreType.values()) {
            folders.add(Paths.get(home.getStore(type)));
        }
        if (lastBootOptions != null) {
            folders.add(Paths.get(lastBootOptions.workspace()));
            addResolvedStores(folders, lastBootOptions);
        }
        if (!isRemoteWorkspaceLocation(bOptions.workspace())) {
            folders.add(Paths.get(home.getWorkspaceLocation(bOptions.workspace())));
        }
        addResolvedStores(folders, bOptions);

        NBootOptionsInfo optionsCopy = bOptions.copy();
        if (firstNonNull(optionsCopy.bot(), false) || !isGraphicalDesktopEnvironment()) {
            optionsCopy.gui(false);
        }
        return deleteAndConfirmAll(folders.stream().sorted().toArray(Path[]::new), force,
                "ATTENTION ! You are about to delete workspaces and all nuts configuration files."
                , optionsCopy, readline);
    }


    private static void addResolvedStores(LinkedHashSet<Path> folders, NBootOptionsInfo options) {
        for (NStoreType type : NStoreType.values()) {
            String path = getStoreLocationPath(options, type);
            if (path != null) {
                folders.add(Paths.get(path));
            }
        }
    }
}
