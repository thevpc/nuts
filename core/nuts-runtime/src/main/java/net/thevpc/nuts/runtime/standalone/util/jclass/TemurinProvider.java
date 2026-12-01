package net.thevpc.nuts.runtime.standalone.util.jclass;

import net.thevpc.nuts.artifact.NVersion;
import net.thevpc.nuts.command.NExec;
import net.thevpc.nuts.core.NStoreKey;
import net.thevpc.nuts.core.NWorkspace;
import net.thevpc.nuts.elem.*;
import net.thevpc.nuts.io.NCp;
import net.thevpc.nuts.io.NPath;
import net.thevpc.nuts.io.NPathOption;
import net.thevpc.nuts.io.NUncompress;
import net.thevpc.nuts.platform.NArchFamily;
import net.thevpc.nuts.platform.NOsFamily;
import net.thevpc.nuts.text.NMsg;
import net.thevpc.nuts.util.NOptional;
import net.thevpc.nuts.runtime.standalone.io.util.NDownloadIntegrity;

import java.time.Instant;
import java.util.List;
import java.util.function.Predicate;
import java.util.stream.Collectors;

public class TemurinProvider implements JavaProvider {
    @Override
    public String getName() {
        return "temurin";
    }

    @Override
    public NOptional<NPath> resolveDownloadPath(String product, int version, NOsFamily os, NArchFamily arch, NPath targetBin) {
        return resolveDownloadUrl(product, version, os, arch).map(x -> x.path);
    }

    @Override
    public NOptional<NPath> resolveAndInstall(String product, int version, NOsFamily os, NArchFamily arch,
                                              NPath targetBin) {
        return resolveAndInstall(product, version, os, arch, targetBin, v -> true);
    }

    @Override
    public NOptional<NPath> resolveAndInstall(String product, int version, NOsFamily os, NArchFamily arch,
            NPath targetBin, Predicate<NVersion> compatible) {
        NOptional<Info> p = resolveDownloadUrl(product, version, os, arch, compatible);
        if (p.isPresent()) {
            String folderName = getName() + "-" + product + "-" + p.get().release + "-" + os.id() + "-" + arch.id();
            NPath folderCache = NPath.of(NStoreKey.ofCache(NWorkspace.of().apiId())).resolve("sdk/java/" + getName() + "/").resolve(folderName);
            NPath folderBin =
                    targetBin == null ?
                            NPath.of(NStoreKey.ofBin(NWorkspace.of().apiId())).resolve("sdk/java/" + getName() + "/").resolve(folderName)
                            : targetBin;
            if (folderBin.resolve("dist/nuts-install-info.tson").isRegularFile()) {
                return NOptional.of(folderBin.resolve("dist"));
            }
            NPath toCache = folderCache.resolve(p.get().path.name());
            if (!toCache.exists()) {
                NCp.of().from(p.get().path)
                        .to(toCache.mkParentDirs())
                        .options(NPathOption.SAFE, NPathOption.LOG, NPathOption.TRACE)
                        .run();
            }
            // never extract/execute a download whose metadata checksum does not match
            NDownloadIntegrity.verify(toCache, p.get().checksum);
            boolean checkFolder = false;
            if (toCache.name().endsWith(".zip")) {
                NUncompress.of().from(toCache).to(folderBin.mkdirs()).run();
                checkFolder = true;
            } else if (toCache.name().endsWith(".tar.gz")) {
                NExec.of()
                        .command("tar", "-xzf", toCache.toString(), "-C", folderBin.mkdirs().toString())
                        .run();
                checkFolder = true;
            }
            if (checkFolder) {
                List<NPath> singleRoot = folderBin.list().stream().filter(x -> x.isDirectory()).collect(Collectors.toList());
                if (singleRoot.size() == 1) {
                    NPath finalFolder = singleRoot.get(0).resolveSibling("dist");
                    singleRoot.get(0).moveTo(finalFolder);
                    NElementWriter.ofPlainTson()
                            .print(NElement.ofObjectBuilder()
                                    .add("vendor", getName())
                                    .add("version", String.valueOf(version))
                                    .add("os", NElement.ofEnum(os))
                                    .add("arch", NElement.ofEnum(arch))
                                    .add("distFolderName", singleRoot.get(0).name())
                                    .add("downloadUrl", p.get().path.toString())
                                    .add("downloadDate", NElement.ofInstant(Instant.now()))
                                    .add("localCachePath", toCache.toString()), finalFolder.resolve("nuts-install-info.tson"));
                    return NOptional.of(finalFolder);
                }
            }
        }
        return NOptional.ofEmpty(NMsg.ofC("java not found : %s"));
    }

    private static class Info {
        NPath path;
        String checksum;
        String release;
    }

    public NOptional<Info> resolveDownloadUrl(
            String product,
            int version,
            NOsFamily os,
            NArchFamily arch
    ) {
        return resolveDownloadUrl(product, version, os, arch, v -> true);
    }

    private NOptional<Info> resolveDownloadUrl(String product, int version, NOsFamily os, NArchFamily arch,
            Predicate<NVersion> compatible) {
        String acceptableOs;
        switch (os) {
            case WINDOWS:
                acceptableOs = "windows";
                break;
            case LINUX:
                acceptableOs = "linux";
                break;
            case MACOS:
                acceptableOs = "mac";
                break;
            case UNIX:
                acceptableOs = "aix";
                break;
            default:
                return NOptional.ofEmpty();
        }
        int pageSize = 20;
        for (int page = 0; ; page++) {
            NArrayElement releases;
            try {
                releases = NElementReader.ofJson().read(NPath.of("https://api.adoptium.net/v3/assets/feature_releases/"
                        + version + "/ga?sort_method=DEFAULT&sort_order=DESC&os=" + acceptableOs
                        + "&image_type=" + product + "&jvm_impl=hotspot&page_size=" + pageSize + "&page=" + page))
                        .asArray().get();
            } catch (RuntimeException ex) {
                return NOptional.ofEmpty(NMsg.ofC("unable to query Temurin for Java %s", version));
            }
            for (NElement entry : releases) {
                NObjectElement release = entry.asObject().get();
                NObjectElement versionData = release.getObject("version_data").orNull();
                if (versionData == null) {
                    continue;
                }
                String releaseName = versionData.getStringValue("semver").orElse("");
                String javaVersion = versionData.getStringValue("openjdk_version").orElse(releaseName);
                if (!releaseName.matches("[0-9][0-9A-Za-z.+_-]*") || !compatible.test(NVersion.of(javaVersion))) {
                    continue;
                }
                NArrayElement binaries = release.getArray("binaries").orNull();
                if (binaries == null) {
                    continue;
                }
                for (NElement binary : binaries) {
                    Info info = findPackage(binary.asObject().get(), product, acceptableOs, arch);
                    if (info != null) {
                        info.release = releaseName;
                        return NOptional.of(info);
                    }
                }
            }
            if (releases.size() < pageSize) {
                return NOptional.ofEmpty();
            }
        }
    }

    private Info findPackage(NObjectElement binary, String product, String os, NArchFamily arch) {
        NArchFamily foundArch = NArchFamily.parse(binary.getStringValue("architecture").orNull()).orNull();
        if (!arch.equals(foundArch) || !os.equals(binary.getStringValue("os").orNull())
                || !product.equals(binary.getStringValue("image_type").orNull())
                || !"hotspot".equals(binary.getStringValue("jvm_impl").orNull())) {
            return null;
        }
        NObjectElement pkg = binary.getObject("package").orNull();
        if (pkg == null) {
            return null;
        }
        String link = pkg.getStringValue("link").orNull();
        String checksum = pkg.getStringValue("checksum").orNull();
        if (link == null || checksum == null) {
            return null;
        }
        Info info = new Info();
        info.path = NPath.of(link);
        info.checksum = checksum;
        return info;
    }
}
