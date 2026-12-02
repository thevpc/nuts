package net.thevpc.nuts.boot.internal.util;

import java.nio.file.Path;
import java.nio.file.Paths;

/** Resolves the workspace root and the default location of bootstrap artifacts. */
public final class NBootWorkspaceLocator {
    private NBootWorkspaceLocator() {
    }

    public static Path resolve(String selector, boolean system) {
        if (!NBootUtils.isValidWorkspaceName(selector)) {
            return Paths.get(NBootUtils.getAbsolutePath(selector));
        }
        String name = NBootUtils.resolveValidWorkspaceName(selector);
        Path home = system ? systemHome() : Paths.get(System.getProperty("user.home"), ".nuts");
        return home.resolve("ws").resolve(name);
    }

    public static Path artifactDirectory(Path workspace) {
        return workspace.resolve("lib").resolve(NBootConstants.Folders.ID);
    }

    private static Path systemHome() {
        if (!NBootUtils.isWindows()) {
            return Paths.get("/etc/opt/nuts");
        }
        String programFiles = System.getenv("ProgramFiles");
        if (NBootUtils.isBlank(programFiles)) {
            String drive = System.getenv("SystemDrive");
            if (NBootUtils.isBlank(drive)) {
                String root = NBootUtils.firstNonBlank(System.getenv("SystemRoot"), System.getenv("windir"));
                drive = root != null && root.length() >= 2 ? root.substring(0, 2) : "C:";
            }
            programFiles = drive + "\\Program Files";
        }
        return Paths.get(programFiles, "nuts");
    }
}
