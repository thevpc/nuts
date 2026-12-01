package net.thevpc.nuts.runtime.standalone.util.jclass;

import net.thevpc.nuts.artifact.*;
import net.thevpc.nuts.command.NExec;
import net.thevpc.nuts.command.NFetchMode;
import net.thevpc.nuts.command.NFetchStrategy;
import net.thevpc.nuts.concurrent.NConcurrent;
import net.thevpc.nuts.core.NSession;
import net.thevpc.nuts.elem.NArrayElement;
import net.thevpc.nuts.elem.NElement;
import net.thevpc.nuts.elem.NElementReader;
import net.thevpc.nuts.core.NStoreKey;
import net.thevpc.nuts.core.NWorkspace;
import net.thevpc.nuts.io.NIn;
import net.thevpc.nuts.io.NTrace;
import net.thevpc.nuts.log.NMsgIntent;
import net.thevpc.nuts.platform.*;
import net.thevpc.nuts.runtime.standalone.util.NCoreLogUtils;
import net.thevpc.nuts.runtime.standalone.io.util.NAtomicFileWriter;
import net.thevpc.nuts.runtime.standalone.repository.impl.maven.util.MavenUtils;
import net.thevpc.nuts.text.*;
import net.thevpc.nuts.util.NBlankable;
import net.thevpc.nuts.io.NPath;
import net.thevpc.nuts.log.NLog;

import net.thevpc.nuts.runtime.standalone.workspace.DefaultNWorkspace;
import net.thevpc.nuts.runtime.standalone.workspace.NWorkspaceUtils;
import net.thevpc.nuts.runtime.standalone.workspace.config.NSdkLocationComparator;
import net.thevpc.nuts.util.*;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.stream.Collectors;
import java.util.regex.Pattern;

public class NJavaSdkUtils {
    private static final Object PROGRESS_LOCK = new Object();
    private static final NVersionComparator JAVA_VERSION_COMPARATOR =
            (a, b) -> normalizedJavaVersion(a).compareTo(normalizedJavaVersion(b));

    // PERF-14: provider detection runs for every discovered JDK path at startup
    private static final String[] JDK_PROVIDER_IDS = {
            "bellsoft", "oracle", "openj9", "liberica", "sap", "graalvm", "temurin",
            "sapmachine", "corretto", "jbr", "azul", "zulu", "semeru"
    };
    private static final String[] JDK_PROVIDER_NAMES = {
            "Bellsoft", "Oracle", "Eclipse OpenJ9", "Bellsoft Liberica", "SAP", "GraalVM",
            "IBM Temurin", "SAP Machine", "Amazon Corretto", "Jetbrains", "Azul Zulu",
            "Azul Zulu", "IBM Semeru"
    };
    private static final Pattern[] JDK_PROVIDER_PATTERNS = buildJdkProviderPatterns();

    private static Pattern[] buildJdkProviderPatterns() {
        Pattern[] result = new Pattern[JDK_PROVIDER_IDS.length];
        for (int i = 0; i < result.length; i++) {
            result[i] = Pattern.compile(".*\\b" + Pattern.quote(JDK_PROVIDER_IDS[i]) + "\\b.*",
                    Pattern.CASE_INSENSITIVE);
        }
        return result;
    }

    private final List<JavaProvider> javaProviders = new ArrayList<>();
    private NRuntimeDistribution hostVm;

    private NJavaSdkUtils() {
        javaProviders.add(new TemurinProvider());
        javaProviders.add(new CorrettoProvider());
        javaProviders.add(new ZuluProvider());
        javaProviders.add(new GraalVMProvider());
        javaProviders.add(new OracleProvider());
    }

    public List<JavaProvider> javaProviders() {
        return javaProviders;
    }

    public static NJavaSdkUtils of() {
        return NWorkspace.of().getOrComputeProperty(NJavaSdkUtils.class.getName(), () -> new NJavaSdkUtils());
    }


    public static Integer defaultJavaMajorVersion() {
        // ?? why 25?
        return 25;
    }

    public static Integer validateJavaMajorVersionOrDefault(String version) {
        return validateJavaMajorVersion(version).orElse(defaultJavaMajorVersion());
    }

    public static NOptional<Integer> validateJavaMajorVersion(String version) {
        if (!NBlankable.isBlank(version)) {
            NVersion v = NVersion.get(version).orNull();
            if (v != null) {
                if (v.isSingleValue()) {
                    Integer e = v.getIntAt(0).orElse(null);
                    if (e != null) {
                        if (e.intValue() == 1) {
                            Integer b = v.getIntAt(1).orElse(null);
                            if (b == null) {
                                return NOptional.of(1);
                            }
                            return NOptional.of(b);
                        }
                        return NOptional.of(e);
                    }
                }
            }
        }
        return NOptional.ofEmpty(NMsg.ofC("invalid java version %s", version));
    }

    public static Integer validateJavaMajorVersionOrDefault(NVersion version) {
        return validateJavaMajorVersion(version).orElse(defaultJavaMajorVersion());
    }

    public NOptional<NRuntimeDistribution> resolveAndInstall(String product, NVersion version, NOsFamily os, NArchFamily arch, String vendor) {
        return resolveAndInstall(product, version, os, arch, vendor, v -> true);
    }

    private NOptional<NRuntimeDistribution> resolveAndInstall(String product, NVersion version,
            NOsFamily os, NArchFamily arch, String vendor, Predicate<NVersion> compatible) {
        List<JavaProvider> acceptableJavaProviders = new ArrayList<>(javaProviders);
        if (!NBlankable.isBlank(vendor)) {
            acceptableJavaProviders = acceptableJavaProviders.stream().filter(x -> NNameFormat.equalsIgnoreFormat(NStringUtils.strip(vendor), x.getName())).collect(Collectors.toList());
        }
        for (JavaProvider javaProvider : acceptableJavaProviders) {
            String product2 = NJavaSdkUtils.validateJavaProduct(product).orElse(NRuntimeDistribution.JAVA_PRODUCT_JDK);
            int version2 = NJavaSdkUtils.validateJavaMajorVersionOrDefault(version);
            NOsFamily os2 = os == null ? NOsFamily.current() : os;
            NArchFamily arch2 = arch == null ? NArchFamily.current() : arch;
            NOptional<NPath> z = javaProvider.resolveAndInstall(product2, version2, os2, arch2, null, compatible);
            if (z.isPresent()) {
                NPath root = z.get();
                NPath macHome = root.resolve("Contents").resolve("Home");
                NRuntimeDistribution installed = resolveJdkLocation(macHome.isDirectory() ? macHome : root, null);
                if (isUsableJava(installed, compatible, NRuntimeDistribution.JAVA_PRODUCT_JDK.equals(product2))) {
                    return NOptional.of(installed);
                }
            }
        }
        Map<String, Object> env = new LinkedHashMap<>();
        if (!NBlankable.isBlank(product)) {
            env.put("product", product);
        }
        if (!NBlankable.isBlank(vendor)) {
            env.put("vendor", vendor);
        }
        if (!NBlankable.isBlank(version)) {
            env.put("version", version);
        }
        if (!NBlankable.isBlank(os)) {
            env.put("os", os);
        }
        if (!NBlankable.isBlank(arch)) {
            env.put("arch", arch);
        }
        return NOptional.ofEmpty(NMsg.ofC("java not found : %s", env));
    }

    public static NOptional<Integer> validateJavaMajorVersion(NVersion version) {
        if (!NBlankable.isBlank(version)) {
            if (version.isSingleValue()) {
                Integer e = version.getIntAt(0).orElse(null);
                if (e != null) {
                    if (e.intValue() == 1) {
                        Integer b = version.getIntAt(1).orElse(null);
                        if (b == null) {
                            return NOptional.of(1);
                        }
                        return NOptional.of(b);
                    }
                    return NOptional.of(e);
                }
            }
        }
        return NOptional.ofEmpty(NMsg.ofC("invalid java version %s", version));
    }

    public static NOptional<String> validateJavaProduct(String product) {
        if (!NBlankable.isBlank(product)) {
            switch (NStringUtils.strip(product).toLowerCase()) {
                case NRuntimeDistribution.JAVA_PRODUCT_JDK: {
                    return NOptional.of(NRuntimeDistribution.JAVA_PRODUCT_JDK);
                }
                case NRuntimeDistribution.JAVA_PRODUCT_JRE: {
                    return NOptional.of(NRuntimeDistribution.JAVA_PRODUCT_JRE);
                }
            }
        }
        return NOptional.ofEmpty(NMsg.ofC("java product : %s", product));
    }

    public static List<NClassLoaderNodeExt> loadNutsClassLoaderNodeExts(NClasspathEntry[] n, boolean java9) {
        List<NClassLoaderNodeExt> list = new ArrayList<>();
        for (NClasspathEntry nn : n) {
            fillNodes(nn, list, java9);
        }
        return list;
    }

    private static void fillNodes(NClasspathEntry n, List<NClassLoaderNodeExt> list, boolean java9) {
        NClassLoaderNodeExt k = new NClassLoaderNodeExt();
        k.node = n;
        k.id = n.id();
        k.path = n.path();
        if (java9) {
            k.moduleInfo = JavaJarUtils.parseModuleInfo(k.path);
            if (k.moduleInfo != null) {
                k.moduleName = k.moduleInfo.module_name;
                for (JavaClassByteCode.ModuleInfoRequired r : k.moduleInfo.required) {
                    if (r.req_name.startsWith("javafx")) {
                        k.requiredJfx.add(r.req_name);
                    }
                }
            } else {
                k.moduleName = JavaJarUtils.parseDefaultModuleName(k.path);
            }
            k.jfx = k.moduleName != null && k.moduleName.startsWith("javafx");

        } else {
            k.jfx = k.id != null && k.id.artifactId() != null && k.id.artifactId().startsWith("javafx") &&
                    k.id.groupId() != null && k.id.groupId().startsWith("org.openjfx");
        }
        list.add(k);
//        for (NClassLoaderNode d : n.dependencies()) {
//            fillNodes(d, list, java9);
//        }
    }

    public static boolean isJava(NId id) {
        if (id != null) {
            return NRuntimeDistributionFamily.JAVA == NRuntimeDistributionFamily.parse(id.artifactId()).orNull();
        }
        return false;
    }

    protected NLog _LOG() {
        return NLog.of(NJavaSdkUtils.class);
    }

    public Predicate<String> createVersionFilterPredicate(String requestedJavaVersion) {
        NVersionFilter versionFilter = createVersionFilter(requestedJavaVersion);
        return createVersionFilterPredicate(versionFilter);
    }

    public Predicate<String> createVersionFilterPredicate(NVersionFilter versionFilter) {
        return new Predicate<String>() {
            @Override
            public boolean test(String sVersion) {
                NVersion version = NVersion.get(sVersion).get();
                if (versionFilter.acceptVersion(version)) {
                    return true;
                }
                // replace 1.6 by 6, and 1.8 by 8
                int a = sVersion.indexOf('.');
                if (a > 0) {
                    NLiteral p = NLiteral.of(sVersion.substring(0, a));
                    if (p.asInt().isPresent() && p.asInt().get() == 1) {
                        String sVersion2 = sVersion.substring(a + 1);
                        NVersion version2 = NVersion.get(sVersion2).get();
                        return versionFilter.acceptVersion(version2);
                    }
                }
                return false;
            }
        };
    }

    public NVersionFilter createVersionFilterExact(String requestedJavaVersion) {
        requestedJavaVersion = NStringUtils.strip(requestedJavaVersion);
        NVersion vv = NVersion.get(requestedJavaVersion).get();
        String singleVersion = vv.singleValue().orNull();
        if (singleVersion != null) {
            requestedJavaVersion = singleVersion;
        }
        return NVersionFilter.ofValue(requestedJavaVersion).get();
    }

    public NVersionFilter createVersionFilter(String requestedJavaVersion) {
        requestedJavaVersion = NStringUtils.strip(requestedJavaVersion);
        NVersion vv = NVersion.get(requestedJavaVersion).get();
        String singleVersion = vv.singleValue().orNull();
        if (singleVersion != null) {
            requestedJavaVersion = "[" + singleVersion + ",[";
        }
        return NVersionFilter.ofValue(requestedJavaVersion).get();
    }

    public NRuntimeDistribution getHostJvm() {
        if (hostVm == null) {
            String appSuffix = NEnv.of().osFamily() == NOsFamily.WINDOWS ? ".exe" : "";
            String product = NRuntimeDistribution.JAVA_PRODUCT_JRE;
            if (new File(System.getProperty("java.home"), "bin" + File.separator + "javac" + (appSuffix)).isFile()) {
                product = NRuntimeDistribution.JAVA_PRODUCT_JDK;
            }
            String vmName = System.getProperty("java.vm.name");          // HotSpot / GraalVM CE
            String variant = vmName.toLowerCase().contains("graalvm") ? "GraalVM CE" :
                    vmName.toLowerCase().contains("hotspot") ? "HotSpot" :
                    vmName;
            NRuntimeDistributionImpl current = new NRuntimeDistributionImpl(
                    NEnv.of().java(),
                    System.getProperty("java.vendor"),
                    product,
                    variant,
                    product + "-" + System.getProperty("java.version"),
                    System.getProperty("java.home"),
                    System.getProperty("java.version"),
                    product,
                    0
            );
            current.configVersion(DefaultNWorkspace.VERSION_SDK_LOCATION);
            hostVm = current;
        }
        return hostVm;
    }

    /**
     * Effective java home of the currently running JVM. On legacy layouts (java 8 and below) the
     * {@code java.home} system property points to the nested {@code jre} folder, so the enclosing
     * folder is used whenever the executable is not found in the direct child.
     *
     * @return java home of the currently running JVM
     * @since 1.0.0
     */
    public static NPath currentJavaHome() {
        String appSuffix = NEnv.of().osFamily() == NOsFamily.WINDOWS ? ".exe" : "";
        NPath home = NPath.of(System.getProperty("java.home"));
        if (home != null) {
            if (home.resolve("bin").resolve("java" + appSuffix).isRegularFile()) {
                return home;
            }
            NPath parent = home.parent();
            if (parent != null && parent.resolve("bin").resolve("java" + appSuffix).isRegularFile()) {
                return parent;
            }
        }
        return home;
    }

    /**
     * Checks whether the given java version spec is a plain version (such as {@code 11}, {@code 1.8.0_452}
     * or {@code 21+35}) rather than an alias such as {@code current} or a registered java installation name.
     *
     * @param javaVersion java version spec
     * @return true if the spec starts with a number and hence can be resolved as a version
     * @since 1.0.0
     */
    public static boolean isJavaVersionSpec(String javaVersion) {
        if (NBlankable.isBlank(javaVersion)) {
            return true;
        }
        String s = NStringUtils.strip(javaVersion);
        int i = 0;
        while (i < s.length() && Character.isDigit(s.charAt(i))) {
            i++;
        }
        return i > 0;
    }

    /**
     * Checks whether the given java version spec denotes the currently running JVM.
     *
     * @param javaVersion java version spec
     * @return true if the spec is {@code current}
     * @since 1.0.0
     */
    public static boolean isCurrentJavaSpec(String javaVersion) {
        return !NBlankable.isBlank(javaVersion)
                && NNameFormat.equalsIgnoreFormat(javaVersion, NRuntimeDistribution.JAVA_VERSION_CURRENT);
    }

    /**
     * Finds a registered java installation by its name.
     *
     * @param name java installation name
     * @return the matching java installation or an empty optional if no java is registered with that name
     * @since 1.0.0
     */
    public NOptional<NRuntimeDistribution> findJavaDistributionByName(String name) {
        NRuntimeDistributionManager manager = NRuntimeDistributionManager.of();
        NOptional<NRuntimeDistribution> r = manager.findRuntimeDistributionByName(NRuntimeDistributionFamily.JAVA, name);
        if (r.isPresent()) {
            return r;
        }
        return manager.findRuntimeDistribution(
                NRuntimeDistributionFamily.JAVA,
                x -> NNameFormat.equalsIgnoreFormat(x.name(), name)
        );
    }

    /**
     * Resolves a java version spec that is not a plain version. Two aliases are supported :
     * <ul>
     *     <li>{@code current} : the java home of the currently running JVM</li>
     *     <li>the name of a registered java installation (see {@link NRuntimeDistribution} of family java)</li>
     * </ul>
     * Such a spec is honored as is : no other java version is searched for and no new jdk is ever provisioned.
     *
     * @param javaVersion java version spec
     * @return the resolved java installation, an empty optional if the spec is a plain version (and hence
     * should be resolved the standard way), or an error optional if the spec is neither a version nor a
     * valid alias
     * @since 1.0.0
     */
    public NOptional<NRuntimeDistribution> resolveJavaDistribution(String javaVersion) {
        if (NBlankable.isBlank(javaVersion)) {
            return NOptional.ofEmpty(NMsg.ofC("java version"));
        }
        String spec = NStringUtils.strip(javaVersion);
        if (isCurrentJavaSpec(spec)) {
            NRuntimeDistribution host = getHostJvm();
            if (host == null || NBlankable.isBlank(host.path())) {
                return NOptional.ofNamedError(NMsg.ofC("current java home '%s'", System.getProperty("java.home")));
            }
            NPath home = currentJavaHome();
            if (home != null && !home.toString().equals(host.path())) {
                host = new NRuntimeDistributionImpl(
                        host.id(), host.vendor(), host.product(), host.variant(),
                        host.name(), home.toString(), host.version(), host.packaging(), host.priority()
                );
            }
            return NOptional.of(host);
        }
        NOptional<NRuntimeDistribution> byName = findJavaDistributionByName(spec);
        if (byName.isPresent()) {
            return byName;
        }
        if (isJavaVersionSpec(spec) || isJavaSelectionPolicy(spec)) {
            return NOptional.ofEmpty(NMsg.ofC("java version %s", spec));
        }
        return NOptional.ofNamedError(NMsg.ofC("'%s' is neither a java version nor a registered java installation name. use '%s' to run with the current jvm",
                spec, NRuntimeDistribution.JAVA_VERSION_CURRENT
        ));
    }

    public static boolean isJavaSelectionPolicy(String spec) {
        return "lowest".equalsIgnoreCase(spec) || prefersLatestJava(spec);
    }

    private static boolean prefersLatestJava(String spec) {
        return "latest".equalsIgnoreCase(spec) || "highest".equalsIgnoreCase(spec);
    }

    public static NVersion normalizedJavaVersion(NVersion version) {
        String value = version.toString();
        return value.startsWith("1.") ? NVersion.of(value.substring(2)) : version;
    }

    public static Predicate<NVersion> javaVersionRequirement(NVersion version) {
        return NBlankable.isBlank(version) ? v -> true : javaVersionFilter(version)::acceptVersion;
    }

    private static NVersionFilter javaVersionFilter(NVersion version) {
        String spec = version.singleValue().map(v -> "[" + v + ",[").orElse(version.toString());
        return NVersionFilter.ofValue(spec, JAVA_VERSION_COMPARATOR).get();
    }

    private static Predicate<Integer> javaMajorRequirement(NVersion version) {
        if (NBlankable.isBlank(version)) {
            return major -> true;
        }
        List<NVersionInterval> intervals = javaVersionFilter(version).intervals().get();
        return major -> {
            NVersion start = NVersion.of(Integer.toString(major));
            NVersion end = NVersion.of(Integer.toString(major + 1));
            for (NVersionInterval interval : intervals) {
                String lower = interval.lowerBound();
                String upper = interval.upperBound();
                if (!NBlankable.isBlank(lower) && JAVA_VERSION_COMPARATOR.compare(NVersion.of(lower), end) >= 0) {
                    continue;
                }
                if (NBlankable.isBlank(upper)) {
                    return true;
                }
                int upperComparedToStart = JAVA_VERSION_COMPARATOR.compare(NVersion.of(upper), start);
                if (upperComparedToStart > 0 || (upperComparedToStart == 0 && interval.isIncludeUpperBound())) {
                    return true;
                }
            }
            return false;
        };
    }

    public static List<NVersion> javaPlatformRequirements(NDescriptor descriptor, boolean hasBytecode) {
        String hint = hasBytecode
                ? descriptor.getProperty(MavenUtils.JAVA_COMPILER_HINT).flatMap(property -> property.value().asString()).orNull()
                : null;
        return descriptor.condition().platform().stream()
                .filter(entry -> !NBlankable.isBlank(entry) && !entry.equals(hint))
                .map(NId::of)
                .filter(NJavaSdkUtils::isJava)
                .map(NId::version)
                .collect(Collectors.toList());
    }

    public NOptional<NRuntimeDistribution> resolveJdkLocation(String javaVersion, boolean jdk,
            boolean searchLocally, boolean provision, String vendor) {
        String spec = NStringUtils.strip(javaVersion);
        if (NBlankable.isBlank(spec) || isJavaSelectionPolicy(spec)) {
            return selectJava(spec, v -> true, major -> true, "", null, null, jdk, searchLocally, provision, vendor);
        }
        NOptional<NRuntimeDistribution> explicit = resolveJavaDistribution(spec);
        if (explicit.isPresent() || explicit.isError()) {
            return explicit;
        }
        NVersion version = NVersion.of(spec);
        return selectJava(null, javaVersionRequirement(version), javaMajorRequirement(version), spec, spec,
                null, jdk, searchLocally, provision, vendor);
    }

    public NOptional<NRuntimeDistribution> resolveApplicationJava(NId appId, String spec, List<NVersion> platform,
            NVersion bytecode, String preferred, boolean provision) {
        List<Predicate<NVersion>> alternatives = platform.stream()
                .map(NJavaSdkUtils::javaVersionRequirement).collect(Collectors.toList());
        Predicate<NVersion> bytecodeRequirement = javaVersionRequirement(bytecode);
        Predicate<NVersion> compatible = v -> bytecodeRequirement.test(v)
                && (alternatives.isEmpty() || alternatives.stream().anyMatch(predicate -> predicate.test(v)));
        List<Predicate<Integer>> platformMajors = platform.stream()
                .map(NJavaSdkUtils::javaMajorRequirement).collect(Collectors.toList());
        Predicate<Integer> bytecodeMajor = javaMajorRequirement(bytecode);
        Predicate<Integer> compatibleMajor = major -> bytecodeMajor.test(major)
                && (platformMajors.isEmpty() || platformMajors.stream().anyMatch(predicate -> predicate.test(major)));
        String requirement = "platform=" + platform + ", bytecode=" + (bytecode == null ? "unknown" : bytecode);
        return selectJava(NStringUtils.strip(spec), compatible, compatibleMajor, requirement, preferred, appId,
                false, true, provision, null);
    }

    private NOptional<NRuntimeDistribution> selectJava(String spec, Predicate<NVersion> compatible,
            Predicate<Integer> compatibleMajor, String requirement, String preferred, NId appId, boolean jdk,
            boolean searchLocally, boolean provision, String vendor) {
        boolean explicit = !NBlankable.isBlank(spec);
        boolean policy = isJavaSelectionPolicy(spec);
        if (explicit && !policy) {
            NOptional<NRuntimeDistribution> alias = resolveJavaDistribution(spec);
            if (alias.isError()) {
                return alias;
            }
            if (alias.isPresent()) {
                NRuntimeDistribution requested = alias.get();
                return isUsableJava(requested, compatible, jdk) ? alias
                        : NOptional.ofNamedError(NMsg.ofC("requested Java '%s' is unavailable or incompatible with %s", spec, requirement));
            }
        }

        Predicate<NVersion> requested = compatible;
        if (explicit && !policy) {
            Predicate<NVersion> exact = validateJavaVersion(createVersionFilterExact(spec));
            requested = compatible.and(exact);
            Integer major = validateJavaMajorVersion(spec).orNull();
            if (major != null && !compatibleMajor.test(major)) {
                return NOptional.ofNamedError(NMsg.ofC("requested Java '%s' is incompatible with %s", spec, requirement));
            }
            if (major != null) {
                compatibleMajor = compatibleMajor.and(major::equals);
            }
            preferred = spec;
        }
        Predicate<NVersion> filter = requested;
        NRuntimeDistributionManager manager = NRuntimeDistributionManager.of();
        List<NRuntimeDistribution> local = new ArrayList<>(manager.findRuntimeDistributions(NRuntimeDistributionFamily.JAVA).toList());
        if (!explicit) {
            NRuntimeDistribution previous = previousJava(appId, local, filter, jdk);
            if (previous != null) {
                return NOptional.of(previous);
            }
            NRuntimeDistribution host = getHostJvm();
            if (isUsableJava(host, filter, jdk)) {
                return NOptional.of(host);
            }
        }
        if (searchLocally) {
            Collections.addAll(local, searchLocalJavaHomes(getHostJvm()));
        }
        NRuntimeDistribution selected = local.stream().filter(x -> isUsableJava(x, filter, jdk))
                .min(javaSelectionOrder(prefersLatestJava(spec))).orElse(null);
        if (selected != null) {
            return NOptional.of(selected);
        }

        if (provision && NSession.of().fetchStrategy().orElse(NFetchStrategy.ONLINE).accept(NFetchMode.REMOTE)
                && NIn.ask().forBoolean(NMsg.ofC("No compatible Java found (%s). Download and install one?", requirement))
                .defaultValue(true).booleanValue()) {
            String workspacePreference = NWorkspace.of().getConfigProperty("nuts.java.preferred")
                    .flatMap(NLiteral::asString).orElse("lowest");
            if (policy) {
                workspacePreference = spec;
                preferred = null;
            }
            selected = provisionJava(filter, compatibleMajor, preferred, workspacePreference, jdk, vendor);
            if (selected != null) {
                manager.addRuntimeDistribution(selected);
                NWorkspace.of().saveConfig();
                return NOptional.of(selected);
            }
        }
        return NOptional.ofNamedError(NMsg.ofC("no compatible Java%s found (%s)",
                explicit ? " for '" + spec + "'" : "", requirement));
    }

    private boolean isUsableJava(NRuntimeDistribution distribution, Predicate<NVersion> compatible, boolean jdk) {
        return distribution != null && (!jdk || NRuntimeDistribution.JAVA_PRODUCT_JDK.equalsIgnoreCase(distribution.product()))
                && !NBlankable.isBlank(distribution.version()) && !NBlankable.isBlank(distribution.path())
                && compatible.test(NVersion.of(distribution.version()))
                && NPath.of(resolveJavaCommandByVersion(distribution, false).get()).isRegularFile();
    }

    private Comparator<NRuntimeDistribution> javaSelectionOrder(boolean highest) {
        Comparator<NRuntimeDistribution> majorOrder = Comparator.comparingInt(
                (NRuntimeDistribution x) -> validateJavaMajorVersion(x.version()).orElse(-1));
        if (highest) {
            majorOrder = majorOrder.reversed();
        }
        return majorOrder.thenComparing(x -> normalizedJavaVersion(NVersion.of(x.version())), Comparator.reverseOrder())
                .thenComparing(Comparator.comparingInt((NRuntimeDistribution x) -> x.priority()).reversed())
                .thenComparing(x -> !NRuntimeDistribution.JAVA_PRODUCT_JDK.equalsIgnoreCase(x.product()))
                .thenComparing(NRuntimeDistribution::path);
    }

    private NRuntimeDistribution previousJava(NId appId, List<NRuntimeDistribution> local,
            Predicate<NVersion> compatible, boolean jdk) {
        if (appId == null) {
            return null;
        }
        try {
            NPath selection = applicationJavaSelection(appId);
            if (selection.isRegularFile()) {
                String home = selection.readString();
                for (NRuntimeDistribution candidate : local) {
                    if (home.equals(candidate.path()) && isUsableJava(candidate, compatible, jdk)) {
                        return candidate;
                    }
                }
                NRuntimeDistribution previous = resolveJdkLocation(NPath.of(home), null);
                if (isUsableJava(previous, compatible, jdk)) {
                    return previous;
                }
            }
        } catch (RuntimeException ex) {
            _LOG().log(NMsg.ofC("Unable to read the previous Java selection for %s", appId).asFine(ex));
        }
        return null;
    }

    public void rememberApplicationJava(NId appId, NRuntimeDistribution distribution) {
        if (appId == null || NWorkspace.of().isReadOnly()) {
            return;
        }
        try {
            NPath selection = applicationJavaSelection(appId);
            if (!selection.isRegularFile() || !distribution.path().equals(selection.readString())) {
                NAtomicFileWriter.write(selection.toPath().get(), StandardCharsets.UTF_8,
                        writer -> writer.write(distribution.path()));
            }
        } catch (RuntimeException ex) {
            _LOG().log(NMsg.ofC("Unable to save the Java selection for %s", appId).asFine(ex));
        }
    }

    private NPath applicationJavaSelection(NId appId) {
        return NPath.of(NStoreKey.ofCache(appId.longId())).resolve("selected-java-home");
    }

    private NRuntimeDistribution provisionJava(Predicate<NVersion> compatible, Predicate<Integer> compatibleMajor,
            String preferred, String workspacePreference, boolean jdk, String vendor) {
        preferred = NStringUtils.strip(preferred);
        workspacePreference = NStringUtils.strip(workspacePreference);
        String policy = isJavaSelectionPolicy(preferred) ? preferred : workspacePreference;
        Set<Integer> majors = new LinkedHashSet<>();
        if (!isJavaSelectionPolicy(preferred)) {
            validateJavaMajorVersion(preferred).ifPresent(majors::add);
            validateJavaMajorVersion(workspacePreference).ifPresent(majors::add);
        }
        for (Integer major : majors) {
            if (compatibleMajor.test(major)) {
                NRuntimeDistribution found = provisionJavaMajor(major, compatible, jdk, vendor);
                if (found != null) {
                    return found;
                }
            } else {
                NTrace.println(NMsg.ofC("Java preference %s is outside the compatible range", major));
            }
        }
        List<Integer> available = availableJavaMajors();
        available.sort(prefersLatestJava(policy) ? Comparator.reverseOrder() : Comparator.naturalOrder());
        for (Integer major : available) {
            if (!majors.contains(major) && compatibleMajor.test(major)) {
                NRuntimeDistribution found = provisionJavaMajor(major, compatible, jdk, vendor);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private NRuntimeDistribution provisionJavaMajor(int major, Predicate<NVersion> compatible, boolean jdk, String vendor) {
        NVersion version = NVersion.of(String.valueOf(major));
        if (!jdk) {
            NRuntimeDistribution jre = resolveAndInstall(NRuntimeDistribution.JAVA_PRODUCT_JRE, version,
                    null, null, vendor, compatible).orNull();
            if (isUsableJava(jre, compatible, false)) {
                return jre;
            }
        }
        NRuntimeDistribution found = resolveAndInstall(NRuntimeDistribution.JAVA_PRODUCT_JDK, version,
                null, null, vendor, compatible).orNull();
        return isUsableJava(found, compatible, true) ? found : null;
    }

    private List<Integer> availableJavaMajors() {
        Set<Integer> majors = new LinkedHashSet<>();
        try {
            NElement response = NElementReader.ofJson().read(NPath.of("https://api.adoptium.net/v3/info/available_releases"));
            NArrayElement releases = response.asObject().get().getArray("available_releases").get();
            for (NElement release : releases) {
                release.asIntValue().ifPresent(majors::add);
            }
        } catch (RuntimeException ex) {
            _LOG().log(NMsg.ofC("Unable to query available Java releases").asFine(ex));
        }
        try {
            NElement response = NElementReader.ofJson().read(NPath.of("https://api.foojay.io/disco/v3.0/major_versions?ga=true"));
            NArrayElement releases = response.asObject().get().getArray("result").get();
            for (NElement release : releases) {
                release.asObject().get().get("major_version").flatMap(NElement::asIntValue).ifPresent(majors::add);
            }
        } catch (RuntimeException ex) {
            _LOG().log(NMsg.ofC("Unable to query Foojay Java releases").asFine(ex));
        }
        return new ArrayList<>(majors);
    }

    public Predicate<NVersion> validateJavaVersion(NVersionFilter versionFilter) {
        return new SpecialJavaVersionPredicate(versionFilter);
    }

    public NRuntimeDistribution[] searchRemoteLocationsAndInstall(String product, NVersion version, String vendor) {
        NOptional<NRuntimeDistribution> e = resolveAndInstall(product, version, null, null, vendor);
        if (e.isPresent()) {
            return new NRuntimeDistribution[]{e.get()};
        }
        return new NRuntimeDistribution[0];
    }

    public NRuntimeDistribution[] searchJdkLocations() {
        return searchLocalJavaHomes(null);
    }

    private NRuntimeDistribution[] searchLocalJavaHomes(NRuntimeDistribution current) {
        String[] conf = {};
        switch (NEnv.of().osFamily()) {
            case LINUX:
            case UNIX:
            case UNKNOWN: {
                conf = new String[]{"/usr/java", "/usr/lib64/jvm", "/usr/lib/jvm", (System.getProperty("java.home") + "/.jdk")};
                break;
            }
            case WINDOWS: {
                conf = new String[]{
                        NPlatformHome.USER.windowsProgramFiles() + "\\Java",
                        NPlatformHome.USER.windowsProgramFilesX86() + "\\Java",
                        NPlatformHome.USER.windowsProgramFiles() + "\\Eclipse Adoptium",
                        NPlatformHome.USER.windowsProgramFilesX86() + "\\Eclipse Adoptium",
                        NPlatformHome.USER.windowsProgramFiles() + "\\Eclipse Foundation",
                        NPlatformHome.USER.windowsProgramFilesX86() + "\\Eclipse Foundation",
                        NPlatformHome.USER.windowsProgramFiles() + "\\AdoptOpenJDK",
                        NPlatformHome.USER.windowsProgramFilesX86() + "\\AdoptOpenJDK",
                        NPlatformHome.USER.windowsProgramFiles() + "\\Amazon Corretto",
                        NPlatformHome.USER.windowsProgramFilesX86() + "\\Amazon Corretto",
                        NPlatformHome.USER.windowsProgramFiles() + "\\Microsoft",
                        NPlatformHome.USER.windowsProgramFilesX86() + "\\Microsoft",
                        NPlatformHome.USER.windowsProgramFiles() + "\\Zulu",
                        NPlatformHome.USER.windowsProgramFilesX86() + "\\Zulu",
                        NPlatformHome.USER.windowsProgramFiles() + "\\BellSoft",
                        NPlatformHome.USER.windowsProgramFilesX86() + "\\BellSoft",
                        NPlatformHome.USER.windowsProgramFiles() + "\\OpenLogic",
                        NPlatformHome.USER.windowsProgramFilesX86() + "\\OpenLogic",
                        NPlatformHome.USER.windowsProgramFiles() + "\\RedHat",
                        NPlatformHome.USER.windowsProgramFilesX86() + "\\RedHat",
                        NPlatformHome.USER.windowsProgramFiles() + "\\Semeru",
                        NPlatformHome.USER.windowsProgramFilesX86() + "\\Semeru",
                        NPlatformHome.USER.windowsProgramFiles() + "\\JetBrains",
                        NPlatformHome.USER.windowsProgramFilesX86() + "\\JetBrains",
                        (System.getProperty("java.home") + "\\.jdk")
                };
                break;
            }
            case MACOS: {
                conf = new String[]{"/Library/Java/JavaVirtualMachines", "/System/Library/Frameworks/JavaVM.framework",
                        (System.getProperty("java.home") + "/.jdk")
                };
                break;
            }
        }
        Set<NPath> candidateHomes = new LinkedHashSet<>();
        for (String location : conf) {
            NPath root = NPath.of(location);
            if (root.isDirectory()) {
                candidateHomes.addAll(root.list());
            }
        }
        // Also include homes reached through JAVA_HOME or PATH.
        String javaHome = System.getenv("JAVA_HOME");
        if (!NBlankable.isBlank(javaHome)) {
            candidateHomes.add(NPath.of(javaHome));
        }
        String pathEnv = System.getenv("PATH");
        if (!NBlankable.isBlank(pathEnv)) {
            for (String p : pathEnv.split(File.pathSeparator)) {
                if (!NBlankable.isBlank(p)) {
                    File f = new File(p);
                    if (f.getName().equalsIgnoreCase("bin") && f.getParentFile() != null) {
                        candidateHomes.add(NPath.of(f.getParentFile().getPath()));
                    }
                }
            }
        }
        Set<NPath> seen = new HashSet<>();
        if (current != null && !NBlankable.isBlank(current.path())) {
            seen.add(javaHomeIdentity(NPath.of(current.path())));
        }
        return scanJavaHomes(candidateHomes, seen);
    }

    private NRuntimeDistribution[] scanJavaHomes(Collection<NPath> candidateHomes, Set<NPath> seen) {
        List<NRuntimeDistribution> all = new ArrayList<>();
        for (NPath home : candidateHomes) {
            try {
                if (seen.add(javaHomeIdentity(home))) {
                    NRuntimeDistribution found = resolveJdkLocation(home, null);
                    if (found != null) {
                        all.add(found);
                    }
                }
            } catch (RuntimeException ex) {
                _LOG().log(NMsg.ofC("Unable to inspect Java home %s", home).asFine(ex));
            }
        }
        all.sort(new NSdkLocationComparator());
        return all.toArray(new NRuntimeDistribution[0]);
    }

    private NPath javaHomeIdentity(NPath home) {
        Path local = home.toPath().orNull();
        if (local != null) {
            try {
                return NPath.of(local.toRealPath());
            } catch (IOException ignored) {
                // A missing or inaccessible candidate is handled by the normal probe.
            }
        }
        return home;
    }

    public Future<NRuntimeDistribution[]> searchJdkLocationsFuture() {
        LinkedHashSet<String> conf = new LinkedHashSet<>();
        NPath file = NPath.of(System.getProperty("java.home")).normalize();
        List<Future<NRuntimeDistribution[]>> all = new ArrayList<>();
        NRuntimeDistribution base = resolveJdkLocation(file, null);
        if (base != null) {
            all.add(CompletableFuture.completedFuture(new NRuntimeDistribution[]{base}));
        }
        switch (NEnv.of().osFamily()) {
            case LINUX:
            case UNIX:
            case UNKNOWN: {
                conf.addAll(Arrays.asList("/usr/java", "/usr/lib64/jvm", "/usr/lib/jvm"));
                break;
            }
            case WINDOWS: {
                conf.addAll(Arrays.asList(
                        NPlatformHome.USER.windowsProgramFiles() + "\\Java",
                        NPlatformHome.USER.windowsProgramFilesX86() + "\\Java"
                ));
                break;
            }
            case MACOS: {
                conf.addAll(Arrays.asList("/Library/Java/JavaVirtualMachines", "/System/Library/Frameworks/JavaVM.framework"));
                break;
            }
        }
        for (String s : conf) {
            all.add(searchJdkLocationsFuture(NPath.of(s)));
        }
        return NConcurrent.executorService().submit(() -> {
            List<NRuntimeDistribution> locs = new ArrayList<>();
            for (Future<NRuntimeDistribution[]> nutsSdkLocationFuture : all) {
                NRuntimeDistribution[] e = nutsSdkLocationFuture.get();
                if (e != null) {
                    locs.addAll(Arrays.asList(e));
                }
            }
            locs.sort(new NSdkLocationComparator());
            return locs.toArray(new NRuntimeDistribution[0]);
        });
    }

    public NRuntimeDistribution[] searchJdkLocations(NPath loc) {
        return loc.isDirectory() ? scanJavaHomes(loc.list(), new HashSet<>()) : new NRuntimeDistribution[0];
    }

    public Future<NRuntimeDistribution[]> searchJdkLocationsFuture(NPath s) {
        List<Future<NRuntimeDistribution>> all = new ArrayList<>();
        if (s == null) {
            return CompletableFuture.completedFuture(new NRuntimeDistribution[0]);
        } else if (s.isDirectory()) {
            for (NPath d : s.list()) {
                all.add(
                        NConcurrent.executorService().submit(() -> {
                            NRuntimeDistribution r = null;
                            try {
                                r = resolveJdkLocation(d, null);
                                if (r != null) {
                                    NWorkspace workspace = NWorkspace.of();
                                    // a private lock: progress lines must not interleave, but nothing else
                                    // that synchronizes on the workspace object should wait for a terminal write
                                    synchronized (PROGRESS_LOCK) {
                                        workspace.currentSession().terminal().printProgress(
                                                NMsg.ofC("detected java %s %s at %s", r.product(),
                                                        NText.ofStyled(r.version(), NTextStyle.version()),
                                                        NCoreLogUtils.forProgressPathString(r.path()))
                                        );
                                    }
                                }
                            } catch (Exception ex) {
                                _LOG().log(NMsg.ofC("error: %s", ex).asError(ex));
                            }
                            return r;
                        })
                );
            }
        }
        return NConcurrent.executorService().submit(() -> {
            List<NRuntimeDistribution> locs = new ArrayList<>();
            for (Future<NRuntimeDistribution> nutsSdkLocationFuture : all) {
                NRuntimeDistribution e = nutsSdkLocationFuture.get();
                if (e != null) {
                    locs.add(e);
                }
            }
            //just reset the line!
            NSession.of().terminal().printProgress(NMsg.ofP(""));
            return locs.toArray(new NRuntimeDistribution[0]);
        });
    }

    public String detectJdkProvider(String name) {
        if (name == null) {
            return null;
        }
        for (int i = 0; i < JDK_PROVIDER_PATTERNS.length; i++) {
            if (JDK_PROVIDER_PATTERNS[i].matcher(name).matches()) {
                return JDK_PROVIDER_NAMES[i];
            }
        }
        return null;
    }

    public NRuntimeDistribution resolveJdkLocation(NPath path, String preferredName) {
        NAssert.requireNamedNonBlank(path, "path");
        String appSuffix = NEnv.of().osFamily() == NOsFamily.WINDOWS ? ".exe" : "";
        NPath bin = path.resolve("bin");
        NPath javaExePath = bin.resolve("java" + appSuffix);
        if (!javaExePath.isRegularFile()) {
            return null;
        }
        String vendor = null;
//        String product = null;
        String variant = null;
        String jdkVersion = null;
        String cmdOutputString = null;
        int cmdRresult = 0;
        boolean loggedError = false;
        try {
            //I do not know why but sometimes, the process exists before receiving stdout result!!
            final int MAX_ITER = 5;
            for (int i = 0; i < MAX_ITER; i++) {
                NExec cmd = NExec.of()
                        .system()
                        .command(javaExePath.toString(), "-version")
                        .grabAll().failFast(true).run();
                cmdRresult = cmd.exitCode();
                cmdOutputString = cmd.grabbedOut();
                if (!cmdOutputString.isEmpty()) {
                    break;
                } else {
                    _LOG()
                            .log(NMsg.ofJ("unable to execute {0}. returned empty string ({1}/{2})", javaExePath, i + 1, MAX_ITER)
                                    .withLevel(i == (MAX_ITER - 1) ? Level.WARNING : Level.FINER).withIntent(NMsgIntent.ALERT)
                            );
                }
            }
            if (!cmdOutputString.isEmpty()) {
                String prefix = "java version \"";
                int i = cmdOutputString.indexOf(prefix);
                if (i >= 0) {
                    i = i + prefix.length();
                    int j = cmdOutputString.indexOf("\"", i);
                    if (i >= 0) {
                        jdkVersion = cmdOutputString.substring(i, j);
                        vendor = "Oracle";
                    }
                }
                if (jdkVersion == null) {
                    prefix = "openjdk version \"";
                    i = cmdOutputString.indexOf(prefix);
                    if (i >= 0) {
                        i = i + prefix.length();
                        int j = cmdOutputString.indexOf("\"", i);
                        if (i > 0) {
                            jdkVersion = cmdOutputString.substring(i, j);
                            if (cmdOutputString.contains("Temurin")) {
                                vendor = "Temurin";
                            } else {
                                vendor = "OpenJDK";
                            }
                        }
                    }
                }
                if (cmdOutputString.contains("Server VM") && cmdOutputString.contains("mixed mode")) {
                    variant = "hotspot";
                }
                if (cmdOutputString.contains("Eclipse OpenJ9")) {
                    variant = "openj9";
                }
                String uu = detectJdkProvider(path.name());
                if (uu != null) {
                    vendor += " " + uu.trim();
                }
            }
        } catch (Exception ex) {
            loggedError = true;
            _LOG()
                    .log(NMsg.ofJ("unable to execute {0}. JDK Home ignored", javaExePath).asErrorAlert(ex));
        }
        if (jdkVersion == null) {
            if (!loggedError) {
                _LOG()
                        .log(NMsg.ofJ("execute {0} failed with result code {1} and result string \"{2}\". JDK Home ignored", javaExePath.toString(), cmdRresult, cmdOutputString)
                                .withLevel(Level.SEVERE).withIntent(NMsgIntent.ALERT));
            }
            return null;
        }
        String product = NRuntimeDistribution.JAVA_PRODUCT_JRE;
        if (bin.resolve("javac" + appSuffix).isRegularFile() && bin.resolve("jps" + appSuffix).isRegularFile()) {
            product = NRuntimeDistribution.JAVA_PRODUCT_JDK;
        }
        if (NBlankable.isBlank(preferredName)) {
            preferredName = product + "-" + vendor + "-" + jdkVersion;
        } else {
            preferredName = NStringUtils.strip(preferredName);
        }
        NRuntimeDistributionImpl r = new NRuntimeDistributionImpl(
                NWorkspaceUtils.of().createSdkId("java", jdkVersion),
                vendor,
                product,
                variant,
                preferredName,
                path.toString(),
                jdkVersion,
                null,
                0
        );
        r.configVersion(DefaultNWorkspace.VERSION_SDK_LOCATION);
        return r;
    }

    public NId createJdkId(String version) {
        NAssert.requireNamedNonBlank(version, "version");
        NVersion jv = NVersion.get(version).get();
        long n1 = jv.getLongAt(0).orElse(0L);
        long n2 = jv.getLongAt(1).orElse(0L);
        long classFileId = 0;
        String standard = n1 + "." + n2;
        if (n1 == 1) {
            classFileId = 44 + n2;
        }
        if (classFileId == 0) {
            classFileId = 52;
        }
        return NIdBuilder.of().artifactId("java")
                .setProperty("s", standard)
                .setProperty("c", String.valueOf(classFileId))
                .version(version)
                .build();
    }

    public NOptional<String> resolveJavaCommandByVersion(String requestedJavaVersion, boolean javaw, boolean jdk, boolean ifNotFoundSearchLocally, boolean ifNotFoundSearchRemotely, String removeVendor) {
        NOptional<NRuntimeDistribution> nutsPlatformLocation = resolveJdkLocation(requestedJavaVersion, jdk, ifNotFoundSearchLocally, ifNotFoundSearchRemotely, removeVendor);
        if (nutsPlatformLocation.isPresent()) {
            return resolveJavaCommandByVersion(nutsPlatformLocation.get(), javaw);
        } else {
            return NOptional.ofNamedEmpty(NMsg.ofC("java '%s'", requestedJavaVersion));
        }
    }

    public NOptional<String> resolveJavaCommandByVersion(NRuntimeDistribution nutsPlatformLocation, boolean javaw) {
        if (nutsPlatformLocation == null) {
            return NOptional.of("command");
        }
        String bestJavaPath = nutsPlatformLocation.path();
        //if (bestJavaPath.contains("/") || bestJavaPath.contains("\\") || bestJavaPath.equals(".") || bestJavaPath.equals("..")) {
        NPath file = NPath.of(bestJavaPath).toAbsolute(NWorkspace.of().workspaceLocation());
        //if (file.isDirectory() && file.resolve("bin").isDirectory()) {
        boolean winOs = NEnv.of().osFamily() == NOsFamily.WINDOWS;
        if (winOs) {
            if (javaw) {
                bestJavaPath = file.resolve("bin").resolve("javaw.exe").toString();
            } else {
                bestJavaPath = file.resolve("bin").resolve("java.exe").toString();
            }
        } else {
            bestJavaPath = file.resolve("bin").resolve("java").toString();
        }
        //}
        //}
        return NOptional.ofNamed(bestJavaPath, "command");
    }

    public static int normalizeJavaVersionAsInt(NVersion version) {
        if (version == null) {
            return -1;
        }
        int min = -1;
        for (NVersionInterval nVersionInterval : version.toFilter().intervals().orElse(new ArrayList<>())) {
            String lowerBound = nVersionInterval.lowerBound();
            String upperBound = nVersionInterval.lowerBound();
            int m = normalizeJavaVersionAsInt0(lowerBound);
            if (m > 0) {
                if (min < m) {
                    min = m;
                }
            }
            m = normalizeJavaVersionAsInt0(upperBound);
            if (m > 0) {
                if (min < m) {
                    min = m;
                }
            }
        }
        return min;
    }

    private static int normalizeJavaVersionAsInt0(String sVersion) {
        if (sVersion == null) {
            return -1;
        }
        NVersion v = NVersion.of(sVersion);
        int i1 = v.getIntAt(0).orElse(0);
        int i2 = v.getIntAt(1).orElse(0);
        if (i1 <= 0) {
            return -1;
        }
        if (i1 == 1) {
            if (i2 <= 1) {
                return i1;
            }
            return i2;
        }
        return -1;
    }

    public String resolveJavaCommandByHome(String javaHome) {
        String appSuffix = NEnv.of().osFamily() == NOsFamily.WINDOWS ? ".exe" : "";
        String exe = "java" + appSuffix;
        if (javaHome == null || javaHome.isEmpty()) {
            javaHome = System.getProperty("java.home");
            if (NBlankable.isBlank(javaHome) || "null".equals(javaHome)) {
                //this may happen is using a precompiled image (such as with graalvm)
                return exe;
            }
        }
        return javaHome + File.separator + "bin" + File.separator + exe;
    }

    private static class SpecialJavaVersionPredicate implements Predicate<NVersion> {
        private final NVersionFilter versionFilter;
        private final boolean alwaysTrue;

        public SpecialJavaVersionPredicate(NVersionFilter versionFilter) {
            this.versionFilter = versionFilter;
            this.alwaysTrue = NBlankable.isBlank(versionFilter);
        }

        @Override
        public boolean test(NVersion found) {
            if (alwaysTrue) {
                return true;
            }
            if (NBlankable.isBlank(found)) {
                return false;
            }
            if (versionFilter.acceptVersion(found)) {
                return true;
            }
            List<NVersionInterval> intervalls = versionFilter.intervals().orElse(new ArrayList<>());
            for (NVersionInterval nVersionInterval : intervalls) {
                if (nVersionInterval.isFixedValue()) {
                    NVersion expected = NVersion.get(nVersionInterval.lowerBound()).orNull();
                    int expected_0 = expected.getIntAt(0).orElse(0);
                    int expected_1 = expected.getIntAt(1).orElse(0);
                    int expected_2 = expected.getIntAt(2).orElse(0);
                    if (expected_0 == 1) {
                        expected_0 = expected_1;
                        expected_1 = expected_2;
                        expected_2 = 0;
                    }
                    int found_0 = found.getIntAt(0).orElse(0);
                    int found_1 = found.getIntAt(1).orElse(0);
                    int found_2 = found.getIntAt(2).orElse(0);
                    if (found_0 == 1) {
                        found_0 = found_1;
                        found_1 = found_2;
                        found_2 = 0;
                    }
                    if (expected_0 != found_0) {
                        return false;
                    }
                    if (expected_1 != 0 && expected_1 != found_1) {
                        return false;
                    }
                    if (expected_2 != 0 && expected_2 != found_2) {
                        return false;
                    }
                } else {
                    return false;
                }
            }
            return true;
        }
    }

}
