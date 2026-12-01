package net.thevpc.nuts.runtime.standalone.util.jclass;

import net.thevpc.nuts.artifact.NVersion;
import net.thevpc.nuts.command.NExec;
import net.thevpc.nuts.core.NStoreKey;
import net.thevpc.nuts.core.NWorkspace;
import net.thevpc.nuts.elem.*;
import net.thevpc.nuts.io.*;
import net.thevpc.nuts.platform.NArchFamily;
import net.thevpc.nuts.platform.NOsFamily;
import net.thevpc.nuts.text.NMsg;
import net.thevpc.nuts.util.NOptional;
import net.thevpc.nuts.runtime.standalone.io.util.NDownloadIntegrity;

import java.time.Instant;
import java.util.List;
import java.util.function.Predicate;
import java.util.stream.Collectors;

public abstract class AbstractDiscoJavaProvider implements JavaProvider {

    protected abstract String getDiscoDistributionName();

    /**
     * Some foojay distributions are version specific (for example GraalVM CE 8
     * is {@code graalvm_ce8}, not {@code graalvm_ce}). Providers can override
     * this to build a valid query for the requested version.
     */
    protected String getDiscoDistributionName(int version) {
        return getDiscoDistributionName();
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
            NPath folderCache = NPath.of(NStoreKey.ofCache(NWorkspace.of().apiId()))
                    .resolve("sdk/java/" + getName() + "/")
                    .resolve(folderName);

            NPath folderBin =
                    targetBin == null ?
                            NPath.of(NStoreKey.ofBin(NWorkspace.of().apiId()))
                                    .resolve("sdk/java/" + getName() + "/")
                                    .resolve(folderName)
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
            } else if (toCache.name().endsWith(".tar.gz") || toCache.name().endsWith(".tgz")) {
                NExec.of()
                        .command("tar", "-xzf", toCache.toString(), "-C", folderBin.mkdirs().toString())
                        .run();
                checkFolder = true;
            }

            if (checkFolder) {
                List<NPath> singleRoot = folderBin.list().stream()
                        .filter(x -> x.isDirectory() && !"dist".equals(x.name()))
                        .collect(Collectors.toList());

                if (singleRoot.size() == 1) {
                    NPath finalFolder = folderBin.resolve("dist");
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
                                            .add("localCachePath", toCache.toString()),
                                    finalFolder.resolve("nuts-install-info.tson"));
                    return NOptional.of(finalFolder);
                }
            }
        }
        return NOptional.ofEmpty(NMsg.ofC("Java package not found for %s %s %s", getName(), version, arch.id()));
    }

    protected static class Info {
        NPath path;
        String checksum;
        String release;
    }

    public NOptional<Info> resolveDownloadUrl(String product, int version, NOsFamily os, NArchFamily arch) {
        return resolveDownloadUrl(product, version, os, arch, v -> true);
    }

    private NOptional<Info> resolveDownloadUrl(String product, int version, NOsFamily os, NArchFamily arch,
            Predicate<NVersion> compatible) {
        String discoOs = null;
        switch (os) {
            case WINDOWS:
                discoOs = "windows";
                break;
            case MACOS:
                discoOs = "macos";
                break;
            case LINUX:
                discoOs = "linux";
                break;
        }
        if (discoOs == null) {
            return NOptional.ofEmpty();
        }

        String discoArch = arch.id();
        switch (arch) {
            case X86_64:
                discoArch = "x64";
                break;
            case X86_32:
                discoArch = "x86";
                break;
            case ARM_64:
                discoArch = "aarch64";
                break;
            case ARM_32:
                discoArch = "arm";
                break;
        }

        String pkgType = "jre".equalsIgnoreCase(product) ? "jre" : "jdk";

        String url = "https://api.foojay.io/disco/v3.0/packages?"
                + "version=" + version
                + "&distro=" + getDiscoDistributionName(version)
                + "&operating_system=" + discoOs
                + "&architecture=" + discoArch
                + "&package_type=" + pkgType
                + "&release_status=ga"
                + "&directly_downloadable=true";

        NElement elem;
        try {
            elem = NElementReader.ofJson().read(NPath.of(url));
        } catch (Exception ex) {
            // One provider must never abort the whole provider loop. foojay
            // answers 400 for unknown/invalid distribution names.
            return NOptional.ofEmpty(NMsg.ofC("unable to query java provider %s : %s", url, ex));
        }
        if (elem.isAnyObject()) {
            NArrayElement results = elem.asObject().get().getArray("result").orNull();
            if (results != null) {
                List<NObjectElement> matching = results.stream().map(NElement::asObject)
                        .filter(NOptional::isPresent).map(NOptional::get)
                        .filter(item -> {
                            String archive = item.getStringValue("archive_type").orElse("");
                            String release = item.getStringValue("java_version").orElse("");
                            return ("tar.gz".equals(archive) || "zip".equals(archive) || "tgz".equals(archive))
                                    && release.matches("[0-9][0-9A-Za-z.+_-]*") && compatible.test(NVersion.of(release));
                        })
                        .sorted((a, b) -> packageVersion(b).compareTo(packageVersion(a)))
                        .collect(Collectors.toList());
                for (NObjectElement item : matching) {
                    Info info = resolvePackage(item);
                    if (info != null) {
                        return NOptional.of(info);
                    }
                }
            }
        }
        return NOptional.ofEmpty();
    }

    private NVersion packageVersion(NObjectElement item) {
        return NJavaSdkUtils.normalizedJavaVersion(NVersion.of(item.getStringValue("java_version").get()));
    }

    private Info resolvePackage(NObjectElement item) {
        String id = item.getStringValue("id").orElse("");
        if (!id.matches("[0-9a-fA-F]+")) {
            return null;
        }
        try {
            NObjectElement response = NElementReader.ofJson().read(
                    NPath.of("https://api.foojay.io/disco/v3.0/ids/" + id)).asObject().get();
            for (NElement entry : response.getArray("result").get()) {
                NObjectElement details = entry.asObject().get();
                String download = details.getStringValue("direct_download_uri").orNull();
                String checksum = details.getStringValue("checksum").orNull();
                if (download != null && checksum != null && !checksum.isEmpty()) {
                    Info info = new Info();
                    info.path = NPath.of(download);
                    info.checksum = checksum;
                    info.release = item.getStringValue("java_version").get();
                    return info;
                }
            }
        } catch (RuntimeException ex) {
            // Try another package or provider if the package details are unavailable.
        }
        return null;
    }
}