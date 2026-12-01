package net.thevpc.nuts.runtime.standalone.repository.impl.toolbox.helpers;

import net.thevpc.nuts.artifact.*;
import net.thevpc.nuts.concurrent.NCachedValue;
import net.thevpc.nuts.core.NConstants;
import net.thevpc.nuts.elem.NElementReader;
import net.thevpc.nuts.io.NCp;
import net.thevpc.nuts.io.NPath;
import net.thevpc.nuts.io.NPathOption;
import net.thevpc.nuts.core.NRepository;
import net.thevpc.nuts.pipeline.NIterator;
import net.thevpc.nuts.pipeline.NStream;
import net.thevpc.nuts.platform.NEnv;
import net.thevpc.nuts.runtime.standalone.definition.NDefinitionHelper;
import net.thevpc.nuts.runtime.standalone.definition.filter.SafeNDefinitionFilter;
import net.thevpc.nuts.runtime.standalone.platform.CorePlatformUtils;
import net.thevpc.nuts.runtime.standalone.repository.impl.toolbox.ToolboxRepoHelper;
import net.thevpc.nuts.runtime.standalone.repository.impl.toolbox.ToolboxRepositoryModel;
import net.thevpc.nuts.runtime.standalone.repository.impl.util.LocalUrlHelper;
import net.thevpc.nuts.runtime.standalone.repository.util.SingleBaseIdFilterHelper;
import net.thevpc.nuts.text.NMsg;
import net.thevpc.nuts.time.NDuration;
import net.thevpc.nuts.util.NStringBuilder;

import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;


public class NetbeansRepoHelper implements ToolboxRepoHelper {
    protected SingleBaseIdFilterHelper baseIdFilterHelper = new SingleBaseIdFilterHelper("org.apache.netbeans:netbeans");
    protected static Map<Integer, NCachedValue<LocalDate>> cachedNetbeansReleaseDates = new ConcurrentHashMap<>();

    @Override
    public NIterator<NId> searchVersions(NId id, NDefinitionFilter filter, NRepository repository) {
        return search(id, filter, new NPath[]{null}, repository);
    }

    @Override
    public boolean acceptId(NId id) {
        return baseIdFilterHelper.accept(id);
    }

    @Override
    public NDescriptor fetchDescriptor(NId id, NRepository repository) {
        //            String r = getUrl(id.getVersion(), ".zip.md5");
        if (!baseIdFilterHelper.accept(id)) {
            return null;
        }
        String r = getUrl(id.version());
        if (r == null) {
            return null;
        }
        int i = id.version().getIntAt(0).orElse(-1);
        int j = id.version().getIntAt(1).orElse(-1);
        String javaVersion = "java#" + minJdkForNetbeans(i);
        return NDescriptorBuilder.of()
                .id(id.longId())
                .icons(
                        "https://upload.wikimedia.org/wikipedia/commons/9/98/Apache_NetBeans_Logo.svg",
                        "https://upload.wikimedia.org/wikipedia/commons/thumb/9/98/Apache_NetBeans_Logo.svg/416px-Apache_NetBeans_Logo.svg.png"
                )
                .packaging("zip")
                .condition(
                        NEnvConditionBuilder.of()
                                .platform(Collections.singletonList(javaVersion))
                )
                .installer(NArtifactCallBuilder.of()
                        .id(NId.of(NConstants.Ids.NSH))
                        .arguments("${NUTS_DEPLOY_INSTALL_SCRIPT}")
                        .scriptName("post-install.sh")
                        .scriptContent(
                                NStringBuilder.of()
                                        .println("####")
                                        .println("echo unzip to ${NUTS_DEPLOY_BIN}/app ...")
                                        .println("unzip --skip-root \"${NUTS_DEPLOY_CONTENT}\" -d \"${NUTS_DEPLOY_BIN}/app\"")
                                        .println("echo prepare executables...")
                                        .println("chmod +x \"${NUTS_DEPLOY_BIN}/app/bin/netbeans\"")
                                        .build()
                        )
                        .build()
                )
                .executor(NArtifactCallBuilder.of()
                        .id(NId.of("exec"))
                        .arguments(
                                NEnv.of().osFamily().isWindow()
                                        ? "${NUTS_DEPLOY_BIN}/app/bin/netbeans.exe"
                                        : "${NUTS_DEPLOY_BIN}/app/bin/netbeans"
                        )
                        .build()
                )
                .description("Apache Netbeans Official Zip Bundle")
                .setProperty(DYNAMIC_DESCRIPTOR, "true")
                .build();
    }

    @Override
    public NIterator<NId> search(NId id, NDefinitionFilter filter, NPath[] basePaths, NRepository repository) {
        if (!baseIdFilterHelper.accept(id, basePaths)) {
            return null;
        }
        // the requested version (when any) must be applied here: the caller
        // (NSearch) aggregates all versions of the artifact and then keeps the
        // latest one, so returning every version regardless of the request used
        // to "upgrade" an explicit #31 request to the newest #32 release.
        SafeNDefinitionFilter safeFilter = new SafeNDefinitionFilter(filter, NMsg.ofC("repo %s", "netbeans"));
        NIdBuilder idBuilder = NIdBuilder.of("org.apache.netbeans", "netbeans");
        NStream<NId> stream1 = NPath.of("htmlfs+https://archive.apache.org/dist/netbeans/netbeans/").stream()
                .filter(path -> path.isDirectory())
                .map(p -> {
                    ///12.0/netbeans-12.0-bin.zip
                    NVersion version = NVersion.get(p.name()).orNull();
                    if (version == null) {
                        return null;
                    }
                    NId candidate = idBuilder.version(version).build();
                    if (!safeFilter.acceptDefinition(NDefinitionHelper.ofIdOnlyFromRepo(candidate, repository, "NetbeansRepoHelper"))) {
                        return null;
                    }
                    return getUrl(version) != null ? candidate : null;
                }).nonNull();
        NStream<NId> stream2 = NPath.of("htmlfs+https://downloads.apache.org/netbeans/netbeans/").stream()
                .filter(path -> path.isDirectory())
                .map(p -> {
                    ///12.0/netbeans-12.0-bin.zip
                    NVersion version = NVersion.get(p.name()).orNull();
                    if (version == null) {
                        return null;
                    }
                    NId candidate = idBuilder.version(version).build();
                    if (!safeFilter.acceptDefinition(NDefinitionHelper.ofIdOnlyFromRepo(candidate, repository, "NetbeansRepoHelper"))) {
                        return null;
                    }
                    return getUrl(version) != null ? candidate : null;
                }).nonNull();
        return stream1.concat(stream2).iterator();
    }

    @Override
    public NPath fetchContent(NId id, NDescriptor descriptor, NRepository repository) {
        if (!baseIdFilterHelper.accept(id)) {
            return null;
        }
        String r = getUrl(id.version());
        NPath localPath = NPath.of(ToolboxRepositoryModel.getIdLocalFile(id.builder().faceContent().build(), repository));
        NCp.of().from(NPath.of(r)).to(localPath)
                .options(NPathOption.SAFE, NPathOption.LOG, NPathOption.TRACE).run();
        return localPath;
    }

    private String getUrl(NVersion version) {
        NPath p = LocalUrlHelper.getOverridePath("https://archive.apache.org/dist/netbeans/netbeans/" + version + "/netbeans-" + version + "-bin.zip");
        if(p.exists()){
            return p.toString();
        }
        p = LocalUrlHelper.getOverridePath("https://downloads.apache.org/netbeans/netbeans/" + version + "/netbeans-" + version + "-bin.zip");
        if(p.exists()){
            return p.toString();
        }
        return null;
    }

    private static LocalDate fetchNetbeansReleaseDate(int nbVersion) {
        return cachedNetbeansReleaseDates.computeIfAbsent(nbVersion, ii -> NCachedValue.of(() -> {
            NPath api = NPath.of("https://api.github.com/repos/apache/netbeans/releases/tags/" + ii);
            String json = api.readString();
            String published = NElementReader.of().read(json).asObject().flatMap(x -> x.getStringValue("published_at")).orNull();
            if (published == null) {
                return LocalDate.now();
            }
            return LocalDate.parse(published.substring(0, 10));
        }).expiry(NDuration.ofHours(1))).get();
    }

    public static int minJdkForNetbeans(int nbVersion) {
        if (nbVersion <= 18) return 8;
        if (nbVersion <= 21) return 11;
        LocalDate nbReleaseDate = fetchNetbeansReleaseDate(nbVersion);
        List<Integer> availableLts = CorePlatformUtils.JAVA_LTS_RELEASES.stream()
                .filter(e -> !e.releaseDate().isAfter(nbReleaseDate))
                .map(CorePlatformUtils.JdkVersionAndReleaseDate::majorVersion)
                .sorted()
                .collect(Collectors.toList());
        if (availableLts.isEmpty()) return 11; // safe floor for NB 22+
        if (availableLts.size() >= 2) {
            return availableLts.get(availableLts.size() - 2); // LTS-1
        }
        return availableLts.get(availableLts.size() - 1); // fallback
    }

}
