package net.thevpc.nuts.runtime.standalone.util.jclass;

import net.thevpc.nuts.artifact.NVersion;
import net.thevpc.nuts.io.NPath;
import net.thevpc.nuts.platform.NArchFamily;
import net.thevpc.nuts.platform.NOsFamily;
import net.thevpc.nuts.util.NOptional;

import java.util.function.Predicate;

public interface JavaProvider {
    String getName();
    NOptional<NPath> resolveDownloadPath(String product,
                                         int version,
                                         NOsFamily os,
                                         NArchFamily arch,
                                         NPath targetBin);

    NOptional<NPath> resolveAndInstall(
            String product,
            int version,
            NOsFamily os,
            NArchFamily arch,
            NPath targetBin
    );
    default NOptional<NPath> resolveAndInstall(String product, int version, NOsFamily os, NArchFamily arch,
            NPath targetBin, Predicate<NVersion> compatible) {
        return resolveAndInstall(product, version, os, arch, targetBin);
    }
}
