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
package net.thevpc.nuts.runtime.standalone.repository.impl.maven.util;

import net.thevpc.nuts.artifact.*;
import net.thevpc.nuts.command.NFetch;
import net.thevpc.nuts.command.NFetchMode;
import net.thevpc.nuts.command.NFetchStrategy;
import net.thevpc.nuts.core.NSession;
import net.thevpc.nuts.core.NWorkspace;
import net.thevpc.nuts.expr.NParseException;
import net.thevpc.nuts.internal.rpi.NDependencyFilterRPI;
import net.thevpc.nuts.io.NIOUtils;
import net.thevpc.nuts.log.NMsgIntent;
import net.thevpc.nuts.platform.NArchFamily;
import net.thevpc.nuts.platform.NOsFamily;
import net.thevpc.nuts.platform.NShellFamily;
import net.thevpc.nuts.core.NRepositorySpec;
import net.thevpc.nuts.core.NRepository;
import net.thevpc.nuts.runtime.standalone.*;
import net.thevpc.nuts.runtime.standalone.util.NCoreLogUtils;
import net.thevpc.nuts.text.NMsg;
import net.thevpc.nuts.text.NText;
import net.thevpc.nuts.util.NBlankable;
import net.thevpc.nuts.cmdline.NArg;
import net.thevpc.nuts.cmdline.NCmdLine;
import net.thevpc.nuts.text.NPositionType;
import net.thevpc.nuts.io.NIOException;
import net.thevpc.nuts.io.NPath;
import net.thevpc.nuts.runtime.standalone.descriptor.util.NDescriptorUtils;
import net.thevpc.nuts.runtime.standalone.repository.impl.maven.pom.*;
import net.thevpc.nuts.runtime.standalone.repository.impl.maven.pom.api.*;
import net.thevpc.nuts.runtime.standalone.format.xml.XmlUtils;
import net.thevpc.nuts.runtime.standalone.util.MapToFunction;
import net.thevpc.nuts.runtime.standalone.xtra.expr.StringTokenizerUtils;
import net.thevpc.nuts.runtime.standalone.io.util.CoreIOUtils;
import net.thevpc.nuts.runtime.standalone.util.CoreNUtils;
import net.thevpc.nuts.log.NLog;
import net.thevpc.nuts.util.*;
import org.w3c.dom.Element;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.logging.Level;
import java.util.stream.Collectors;

/**
 * Created by vpc on 2/20/17.
 */
public class MavenUtils {
    public static final String JAVA_COMPILER_HINT = "nuts.internal.java.compiler-hint";


    /**
     * name of the maven settings sub-repository pointing to the local maven
     * repository (the maven {@code localRepository} setting, {@code ~/.m2/repository}
     * by default). This is the name to use in {@code --repos} selectors.
     */
    public static final String LOCAL_MAVEN_REPO_NAME = "maven-local";

    /**
     * name of the maven settings sub-repository pointing to the remote maven
     * repository (the maven {@code remoteRepository} setting, maven central by default).
     */
    public static final String CENTRAL_MAVEN_REPO_NAME = "maven-central";

    /**
     * prefix of the maven settings sub-repository names coming from maven
     * {@code profiles} and {@code mirrors} entries.
     */
    public static final String EXTRA_MAVEN_REPO_NAME = "maven-extra";


    private MavenUtils() {
    }

    public static MavenUtils of() {
        MavenUtils wp = (MavenUtils) NWorkspace.of().properties().get(MavenUtils.class.getName());
        if (wp == null) {
            wp = new MavenUtils();
            NWorkspace.of().setProperty(MavenUtils.class.getName(), wp);
        }
        return wp;
    }

    public static NPomIdResolver createPomIdResolver() {
        NPomIdResolver wp = (NPomIdResolver) NWorkspace.of().properties().get(NPomIdResolver.class.getName());
        if (wp == null) {
            wp = new NPomIdResolver();
            NWorkspace.of().setProperty(NPomIdResolver.class.getName(), wp);
        }
        return wp;
    }

    public List<NId> toNutsId(List<NPomId> ids) {
        return ids.stream().map(this::toNutsId).collect(Collectors.toList());
    }

    public NDependency[] toNutsDependencies(NPomDependency[] deps, NPom pom, NPomProfileActivation ac, String profile) {
        NDependency[] a = new NDependency[deps.length];
        for (int i = 0; i < deps.length; i++) {
            a[i] = toNutsDependency(deps[i], pom, ac, profile);
        }
        return a;
    }

    public NId toNutsId(NPomId d) {
        return NIdBuilder.of(d.getGroupId(), d.getArtifactId()).version(toNutsVersion(d.getVersion())).build();
    }

    public NEnvCondition toCondition(String os0, String arch0, NPomProfileActivation a, String profile) {
//        if (a == null) {
//            return null;
//        }
        NOsFamily os = NOsFamily.parse(os0).orNull();
        NArchFamily arch = NArchFamily.parse(arch0).orNull();
        String osVersion = null;
        String platform = null;
        Map<String, String> props = new LinkedHashMap<>();
        if (a != null) {
            if (!NBlankable.isBlank(a.getOsVersion())) {
                osVersion = a.getOsVersion();
            }
            if (!NBlankable.isBlank(a.getOsArch())) {
                arch = NArchFamily.parse(a.getOsArch()).orNull();
            }
            if (!NBlankable.isBlank(a.getOsName())) {
                NOsFamily os2 = NOsFamily.parse(a.getOsName()).orNull();
                if (os2 != null) {
                    os = os2;
                }
            } else if (!NBlankable.isBlank(a.getOsFamily())) {
                NOsFamily os2 = NOsFamily.parse(a.getOsFamily()).orNull();
                if (os2 != null) {
                    os = os2;
                }
            }
            if (!NBlankable.isBlank(a.getJdk())) {
                platform = "java#" + toNutsVersion(a.getJdk());
            }
            if (a.getPropertyName() != null) {
                props.put(a.getPropertyName(), a.getPropertyValue());
            }

        }
        String oss = null;
        if (os != null) {
            oss = (osVersion == null ? os.id() : (os.id() + "#" + osVersion));
        }
        String ars = null;
        if (arch != null) {
            ars = arch.id();
        }
        NEnvConditionBuilder bb = new DefaultNEnvConditionBuilder()
                .os(oss == null ? null : Collections.singletonList(oss))
                .arch(ars == null ? null : Collections.singletonList(ars))
                .platform(platform == null ? null : Collections.singletonList(platform))
                .profile(profile == null ? null : Collections.singletonList(profile));
        bb.setProperties(props);
        return bb.build();
    }

    public NDependency toNutsDependency(NPomDependency d, NPom pom, NPomProfileActivation a, String profile) {
        String s = d.getScope();
        if (s == null) {
            s = "";
        }
        s = s.trim();
        NDependencyScope dependencyScope = NDependencyScope.API;
        switch (s) {
            case "":
            case "compile": {
                dependencyScope = NDependencyScope.API;
                break;
            }
            case "test": {
                dependencyScope = NDependencyScope.TEST_API;
                break;
            }
            case "system": {
                dependencyScope = NDependencyScope.SYSTEM;
                break;
            }
            case "runtime": {
                dependencyScope = NDependencyScope.RUNTIME;
                break;
            }
            case "provided": {
                dependencyScope = NDependencyScope.PROVIDED;
                break;
            }
            case "import": {
                dependencyScope = NDependencyScope.IMPORT;
                break;
            }
            default: {
                dependencyScope = NDependencyScope.parse(s).orElse(NDependencyScope.API);
                if (dependencyScope == null) {
                    LOG()
                            .log(NMsg.ofJ("unable to parse maven scope {0} for {1}", s, d)
                                    .asFinestFail()
                            );
                    dependencyScope = NDependencyScope.API;
                }
            }
        }
        return NDependencyBuilder.of()
                .groupId(d.getGroupId())
                .artifactId(d.getArtifactId())
                .classifier(d.getClassifier())
                .version(toNutsVersion((d.getVersion())))
                .optional(d.getOptional())
                .scope(dependencyScope.id())
                .condition(toCondition(d.getOs(), d.getArch(), a, profile))
                .type(d.getType())
                .exclusions(toNutsId(Arrays.asList(d.getExclusions())))
                .build();
    }

    private NLog LOG() {
        return NLog.of(MavenUtils.class);
    }

    public NDescriptor parsePomXml(InputStream stream, NFetchMode fetchMode, String urlDesc, NRepository repository) {
        long startTime = System.currentTimeMillis();
        try {
            if (stream == null) {
                return null;
            }
            byte[] bytes = NIOUtils.loadByteArray(stream);
            if (bytes.length == 0) {
                return null;
            }
            InputStream bytesStream = CoreIOUtils.createBytesStream(bytes,
                    urlDesc == null ? NMsg.ofNtf("pom.xml") : NMsg.ofNtf(urlDesc), "text/xml",
                    StandardCharsets.UTF_8.name(), urlDesc == null ? "pom.xml" : urlDesc);
            NPom pom = null;
            try {
                pom = new NPomXmlParser().parse(bytesStream);
            } catch (Exception ex) {
                long time = System.currentTimeMillis() - startTime;
                LOG()
                        .log(NMsg.ofJ("not a valid pom xml file {0}/ ignored", urlDesc)
                                .withLevel(Level.FINEST).withIntent(NMsgIntent.FAIL).withDurationMillis(time)
                        );
                return null;
            }
            LinkedHashSet<NDescriptorFlag> flags = new LinkedHashSet<>();
            if (NLiteral.of(pom.getProperties().get("nuts.executable")).asBoolean().orElse(false)) {
                flags.add(NDescriptorFlag.EXEC);
            } else {
                final Element ee = pom.getXml().getDocumentElement();
                if (XmlUtils.testNode(ee, x -> {
                    if (x instanceof Element) {
                        Element e = (Element) x;
                        if (XmlUtils.isNode(e, "build", "plugins", "plugin", "configuration", "archive", "manifest", "mainClass")) {
                            return true;
                        }
                        return NStringUtils.strip(e.getTextContent()).equals("exec-war-only") &&
                                XmlUtils.isNode(e, "build", "plugins", "plugin", "executions", "execution", "goals", "goal");
                    }
                    return false;
                })) {
                    flags.add(NDescriptorFlag.EXEC);
                    flags.add(NDescriptorFlag.PLATFORM_APP);
                }
            }
            if (NLiteral.of(pom.getProperties().get("nuts.application")).asBoolean().orElse(false)) {
                flags.add(NDescriptorFlag.NUTS_APP);
                flags.add(NDescriptorFlag.EXEC);
            }
            if (NLiteral.of(pom.getProperties().get("nuts.gui")).asBoolean().orElse(false)) {
                flags.add(NDescriptorFlag.GUI);
                flags.add(NDescriptorFlag.EXEC);
            }
            if (NLiteral.of(pom.getProperties().get("nuts.term")).asBoolean().orElse(false)) {
                flags.add(NDescriptorFlag.TERM);
                flags.add(NDescriptorFlag.EXEC);
            }
            if (pom.getPackaging().isEmpty()) {
                pom.setPackaging("jar");
            }

            long time = System.currentTimeMillis() - startTime;
            if (fetchMode == null) {
                fetchMode = NFetchMode.REMOTE;
            }
            String fetchString = "[" + NStringUtils.formatAlign(fetchMode.id(), 7, NPositionType.FIRST) + "] ";
            LOG()
                    .log(NMsg.ofJ("{0}{1} parse pom    {2}", fetchString,
                            NStringUtils.formatAlign(repository == null ? "<no-repo>" : repository.name(), 20, NPositionType.FIRST),
                            NText.ofStyledPath(urlDesc)
                    ).withLevel(Level.FINEST).withIntent(NMsgIntent.SUCCESS).withDurationMillis(time));

            String icons = pom.getProperties().get("nuts.icons");
            if (icons == null) {
                icons = "";
            }
            String categories = pom.getProperties().get("nuts.categories");
            if (categories == null) {
                categories = "";
            }
            NPomProfile[] profiles = pom.getProfiles();//Arrays.stream(pom.getProfiles()).filter(x -> acceptRuntimeActivation(x.getActivation())).toArray(PomProfile[]::new);
            List<NDependency> deps = new ArrayList<>(
                    Arrays.asList(toNutsDependencies(pom.getDependencies(), pom, null, null)));
            for (NPomProfile profile : profiles) {
                deps.addAll(Arrays.asList(toNutsDependencies(profile.getDependencies(), pom, profile.getActivation(), profile.getId())));
            }
            List<NDependency> depsM = new ArrayList<>(
                    Arrays.asList(toNutsDependencies(pom.getDependenciesManagement(), pom, null, null)));
            for (NPomProfile profile : profiles) {
                depsM.addAll(Arrays.asList(toNutsDependencies(profile.getDependenciesManagement(), pom, profile.getActivation(), profile.getId())));
            }
            List<NDescriptorProperty> props = new ArrayList<>();
            for (Map.Entry<String, String> e : pom.getProperties().entrySet()) {
                props.add(new DefaultNDescriptorPropertyBuilder().name(e.getKey())
                        .value(e.getValue()).build());
            }
            for (NPomProfile profile : profiles) {
                for (Map.Entry<String, String> e : profile.getProperties().entrySet()) {
                    props.add(new DefaultNDescriptorPropertyBuilder()
                            .name(e.getKey())
                            .value(e.getValue())
                            .condition(toCondition(null, null, profile.getActivation(), profile.getId()))
                            .build());
                }
            }
            String javaRequirement = NStringUtils.stripToNull(pom.getProperties().get("nuts.java"));
            if (javaRequirement == null) {
                for (String key : new String[]{"maven.compiler.release", "maven.compiler.target", "project.target.level"}) {
                    javaRequirement = NStringUtils.stripToNull(pom.getProperties().get(key));
                    if (javaRequirement != null) {
                        props.add(new DefaultNDescriptorPropertyBuilder().name(JAVA_COMPILER_HINT)
                                .value("java#" + javaRequirement).build());
                        break;
                    }
                }
            }
            NEnvConditionBuilder condition = new DefaultNEnvConditionBuilder()
                    .platform(Collections.singletonList(javaRequirement == null ? "java" : "java#" + javaRequirement));
            String javaPreferred = NStringUtils.stripToNull(pom.getProperties().get("nuts.java.preferred"));
            if (javaPreferred != null) {
                condition.platformPreference(javaPreferred);
            }

            Set<String> toRemoveProps = new LinkedHashSet<>();
            NArtifactCall installerCall = parseCall(
                    pom.getProperties().get("nuts.installer"),
                    pom.getProperties().get("nuts.installer.scriptName"),
                    pom.getProperties().get("nuts.installer.scriptContent")
            );
            NArtifactCall executorCall = parseCall(
                    pom.getProperties().get("nuts.executor"),
                    pom.getProperties().get("nuts.executor.scriptName"),
                    pom.getProperties().get("nuts.executor.scriptContent")
            );
            LinkedHashSet<NIdLocation> idLocations = new LinkedHashSet<>();
            NIdLocation idLocation = parseLocation(pom.getProperties(), "nuts.location", toRemoveProps);
            if (idLocation != null) {
                idLocations.add(idLocation);
            }
            String genericName = pom.getProperties().get("nuts.genericName");
            idLocation = parseLocation(pom.getProperties(), "nuts.location.0", toRemoveProps);
            if (idLocation != null) {
                idLocations.add(idLocation);
            }
            for (int i = 0; i < 32; i++) {
                idLocation = parseLocation(pom.getProperties(), "nuts.location." + i, toRemoveProps);
                if (idLocation != null) {
                    idLocations.add(idLocation);
                } else {
                    break;
                }
            }

            //delete special properties
            for (Iterator<NDescriptorProperty> iterator = props.iterator(); iterator.hasNext(); ) {
                NDescriptorProperty prop = iterator.next();
                if (prop.condition().isBlank()) {
                    String n = prop.name();
                    switch (n) {
                        case "nuts.installer":
                        case "nuts.executor":
                        case "nuts.categories":
                        case "nuts.icons":
                        case "nuts.term":
                        case "nuts.gui":
                        case "nuts.application":
                        case "nuts.executable":
                        case "nuts.genericName": {
                            iterator.remove();
                            break;
                        }
                        default: {
                            if (toRemoveProps.contains(n)) {
                                iterator.remove();
                            }
                        }
                    }
                }
            }
            return new DefaultNDescriptorBuilder()
                    .id(toNutsId(pom.getPomId()))
                    .parents(pom.getParent() == null ? null : Collections.singletonList(toNutsId(pom.getParent())))
                    .packaging(pom.getPackaging())
                    .flags(flags)
                    .name(pom.getName())
                    .description(pom.getDescription())
                    .locations(new ArrayList<>(idLocations))
                    .condition(condition)
                    .dependencies(deps)
                    .standardDependencies(depsM)
                    .categories(
                            StringTokenizerUtils.splitDefault(categories).stream()
                                    .map(NStringUtils::strip)
                                    .filter(x -> !x.isEmpty())
                                    .collect(Collectors.toList())
                    )
                    .installer(installerCall)
                    .executor(executorCall)
                    .icons(
                            StringTokenizerUtils.splitDefault(icons).stream()
                                    .map(NStringUtils::strip)
                                    .filter(x -> !x.isEmpty())
                                    .collect(Collectors.toList())
                    )
                    .licenses(
                            pom.getLicenses() == null ? new ArrayList<>() :
                                    Arrays.stream(pom.getLicenses()).map(x -> {
                                        return new DefaultNDescriptorLicense(
                                                x.getName(),
                                                x.getName(),
                                                x.getUrl(),
                                                x.getDistribution(),
                                                x.getComments(),
                                                null,
                                                new LinkedHashMap<>()
                                        );
                                    }).collect(Collectors.toList())
                    )
                    .contributors(
                            pom.getContributors() == null ? new ArrayList<>() :
                                    Arrays.stream(pom.getContributors()).map(x -> {
                                        return new DefaultNDescriptorContributor(
                                                x.getEmail(),
                                                x.getName(),
                                                x.getUrl(),
                                                x.getEmail(),
                                                new ArrayList<String>(),
                                                x.getTimeZone(),
                                                new ArrayList<String>(),
                                                new DefaultNDescriptorOrganization(
                                                        x.getOrganization(),
                                                        x.getOrganization(),
                                                        x.getOrganizationUrl(),
                                                        null,
                                                        new LinkedHashMap<>()
                                                ),
                                                x.getProperties() == null ? new LinkedHashMap<>() : new LinkedHashMap<>(x.getProperties()),
                                                null
                                        );
                                    }).collect(Collectors.toList())
                    )
                    .developers(
                            pom.getDevelopers() == null ? new ArrayList<>() :
                                    Arrays.stream(pom.getDevelopers()).map(x -> {
                                        return new DefaultNDescriptorContributor(
                                                x.getEmail(),
                                                x.getName(),
                                                x.getUrl(),
                                                x.getEmail(),
                                                new ArrayList<String>(),
                                                x.getTimeZone(),
                                                new ArrayList<String>(),
                                                new DefaultNDescriptorOrganization(
                                                        x.getOrganization(),
                                                        x.getOrganization(),
                                                        x.getOrganizationUrl(),
                                                        null,
                                                        new LinkedHashMap<>()
                                                ),
                                                x.getProperties() == null ? new LinkedHashMap<>() : new LinkedHashMap<>(x.getProperties()),
                                                null
                                        );
                                    }).collect(Collectors.toList())
                    )
                    .genericName(genericName)
                    .setProperties(props)
                    .build();
        } catch (Exception e) {
            long time = System.currentTimeMillis() - startTime;
            LOG()
                    .log(NMsg.ofJ("caching pom file {0}", urlDesc)
                            .withLevel(Level.FINEST).withIntent(NMsgIntent.FAIL).withDurationMillis(time)
                    );
            throw new NParseException(NMsg.ofC("error parsing %s", urlDesc), e);
        }
    }

    private NIdLocation parseLocation(Map<String, String> properties, String propName, Set<String> toRemoveProps) {
        String url = properties.get(propName + ".url");
        String region = properties.get(propName + ".region");
        String classifier = properties.get(propName + ".classifier");
        if (!NBlankable.isBlank(url)) {
            toRemoveProps.add(propName + ".url");
            toRemoveProps.add(propName + ".region");
            toRemoveProps.add(propName + ".classifier");
            return new NIdLocation(NStringUtils.stripToNull(url), NStringUtils.stripToNull(region), NStringUtils.stripToNull(classifier));
        }
        return null;
    }

//    private boolean acceptRuntimeActivation(PomProfileActivation activation) {
//        if (activation == null) {
//            return false;
//        }
//        return true;
//    }

    public String toNutsVersion(String version) {
        /// maven : [cc] [co)(oc] (oo)
        /// nuts  : [cc] [co[]oc] ]oo[
        return version == null ? null : version.replace("(", "]").replace(")", "[");
    }

    public NDescriptor parsePomXmlAndResolveParents(NPath path, NFetchMode fetchMode, NRepository repository) {
        try {
            NSession session = NSession.of();
            session.terminal().printProgress(NMsg.ofC("%-8s %s", "parse", NCoreLogUtils.forProgress(path)));
            try (InputStream is = path.inputStream()) {
                NDescriptor nutsDescriptor = parsePomXmlAndResolveParents(is, fetchMode, path.toString(), repository);
                if (nutsDescriptor!=null && nutsDescriptor.id().artifactId() == null) {
                    //why name is null ? should check out!
                    if (LOG().isLoggable(Level.FINE)) {
                        LOG()
                                .log(NMsg.ofJ("unable to fetch valid descriptor artifactId from {0} : resolved id was {1}", path, nutsDescriptor.id()).asFineFail());
                    }
                    return null;
                }
                return nutsDescriptor;
            }
        } catch (IOException ex) {
            throw new NIOException(ex);
        }
    }

    /**
     * Choose how a parent POM should be resolved. A descriptor parsed from a
     * local repository must still be able to reach the remote repository for
     * its parent (unless the whole session is offline), otherwise artifacts
     * installed in {@code ~/.m2} without their parent POM cannot be used.
     */
    private static NFetchStrategy resolveParentFetchStrategy(NFetchMode fetchMode) {
        if (fetchMode == NFetchMode.REMOTE) {
            return NFetchStrategy.ONLINE;
        }
        NFetchStrategy sessionStrategy = null;
        try {
            sessionStrategy = NSession.of().fetchStrategy().orDefault();
        } catch (Exception ex) {
            // no session/workspace available : keep the local-first behaviour
        }
        return sessionStrategy == NFetchStrategy.OFFLINE
                ? NFetchStrategy.OFFLINE : NFetchStrategy.ONLINE;
    }

    public NDescriptor parsePomXmlAndResolveParents(InputStream stream, NFetchMode fetchMode, String urlDesc, NRepository repository) {
        NDescriptor nutsDescriptor = null;
//        if (session == null) {
//            session = ws.createSession();
//        }
        try {
            try {
//            bytes = IOUtils.loadByteArray(stream, true);
                nutsDescriptor = parsePomXml(stream, fetchMode, urlDesc, repository);
                if(nutsDescriptor==null){
                    return null;
                }
                HashMap<String, String> properties = new HashMap<>();
                NId parentId = null;
                for (NId nutsId : nutsDescriptor.parents()) {
                    parentId = nutsId;
                }
                NDescriptor parentDescriptor = null;
                if (parentId != null) {
                    if (!CoreNUtils.isEffectiveId(parentId)) {
                        try {
                            // A parent POM is build-time metadata: it is not necessarily co-located
                            // with the artifact that references it. This is especially true for an
                            // artifact parsed from a local repository (maven-local) whose parent was
                            // only ever published remotely (or is simply not installed in ~/.m2).
                            // Do not inherit the child's fetch mode here: a local child used to force
                            // an OFFLINE parent lookup, which made `nuts install <app>` fail on a fresh
                            // machine with "artifact found, but one of its parents is not".
                            // Stay offline only when the whole session is offline.
                            parentDescriptor = NFetch.of(parentId)
                                    .transitive(true)
                                    .fetchStrategy(resolveParentFetchStrategy(fetchMode))
                                    .dependencyFilter(NDependencyFilter.ofRunnable())
                                    .getResultDescriptor();
                        } catch (NException ex) {
                            throw ex;
                        } catch (Exception ex) {
                            throw new NArtifactNotFoundException(nutsDescriptor.id(), NMsg.ofC("unable to resolve %s parent %s", nutsDescriptor.id(), parentId, ex));
                        }
                        parentId = parentDescriptor.id();
                    }
                }
                if (parentId != null) {
                    properties.put("parent.groupId", parentId.groupId());
                    properties.put("parent.artifactId", parentId.artifactId());
                    properties.put("parent.version", parentId.version().value());

                    properties.put("project.parent.groupId", parentId.groupId());
                    properties.put("project.parent.artifactId", parentId.artifactId());
                    properties.put("project.parent.version", parentId.version().value());
                    nutsDescriptor = NDescriptorUtils.applyProperties(nutsDescriptor.builder(), properties).build();
                }
                NId thisId = nutsDescriptor.id();
                if (!CoreNUtils.isEffectiveId(thisId)) {
                    if (parentId != null) {
                        if (NBlankable.isBlank(thisId.groupId())) {
                            thisId = thisId.builder().groupId(parentId.groupId()).build();
                        }
                        if (NBlankable.isBlank(thisId.version().value())) {
                            thisId = thisId.builder().version(parentId.version().value()).build();
                        }
                    }
                    HashMap<NId, NDescriptor> cache = new HashMap<>();
                    Set<String> done = new HashSet<>();
                    Stack<NId> todo = new Stack<>();
                    todo.push(nutsDescriptor.id());
                    cache.put(nutsDescriptor.id(), nutsDescriptor);
                    while (todo.isEmpty()) {
                        NId pid = todo.pop();
                        NDescriptor d = cache.get(pid);
                        if (d == null) {
                            try {
                                d = NFetch.of(pid)
                                        .dependencyFilter(NDependencyFilter.ofRunnable())
                                        .getResultDescriptor();
                            } catch (NException ex) {
                                throw ex;
                            } catch (Exception ex) {
                                throw new NArtifactNotFoundException(nutsDescriptor.id(), NMsg.ofC("unable to resolve %s parent %s", nutsDescriptor.id(), pid, ex));
                            }
                        }
                        done.add(pid.shortName());
                        if (CoreNUtils.containsVars(thisId)) {
                            thisId = NDescriptorUtils.applyProperties(thisId.builder(), new MapToFunction<>(
                                    NDescriptorUtils.getPropertiesMap(d.properties())
                            )).build();
                        } else {
                            break;
                        }
                        for (NId nutsId : d.parents()) {
                            if (!done.contains(nutsId.shortName())) {
                                todo.push(nutsId);
                            }
                        }
                    }
                    if (CoreNUtils.containsVars(thisId)) {
                        throw new NArtifactNotFoundException(nutsDescriptor.id(), NMsg.ofC("unable to resolve %s parent %s", nutsDescriptor.id(), parentId));
                    }
                    nutsDescriptor = nutsDescriptor.builder().id(thisId).build();
                }
                NDescriptorProperty nutsPackaging = nutsDescriptor.getProperty("nuts-packaging").orNull();
                if (nutsPackaging != null && !NBlankable.isBlank(nutsPackaging.value())) {
                    nutsDescriptor = nutsDescriptor.builder().packaging(nutsDescriptor.getPropertyValue("nuts-packaging")
                                    .flatMap(NLiteral::asString).get())
                            .build();
                }
                properties.put("pom.groupId", thisId.groupId());
                properties.put("pom.version", thisId.version().value());
                properties.put("pom.artifactId", thisId.artifactId());
                properties.put("project.groupId", thisId.groupId());
                properties.put("project.artifactId", thisId.artifactId());
                properties.put("project.version", thisId.version().value());
                properties.put("version", thisId.version().value());
                nutsDescriptor = NDescriptorUtils.applyProperties(
                        nutsDescriptor/*.setProperties(properties, true)*/.builder(), properties
                ).build();
            } finally {
                if (stream != null) {
                    stream.close();
                }
            }
        } catch (IOException ex) {
            throw new NIOException(ex);
        } catch (Exception ex) {
            throw new NParseException(NMsg.ofC("error Parsing %s", urlDesc), ex);
        }
        return nutsDescriptor;
    }

//    public Iterator<NutsId> createArchetypeCatalogIterator(InputStream stream, NutsIdFilter filter, boolean autoClose) {
//        Iterator<PomId> it = ArchetypeCatalogParser.createArchetypeCatalogIterator(stream, filter == null ? null : new PomIdFilter() {
//            @Override
//            public boolean accept(PomId id) {
//                return filter.acceptId(toNutsId(id), session);
//            }
//        }, autoClose);
//        return IteratorBuilder.of(
//                NutsIterator.of(it, stream.toString()),
//                session).map(NutsFunction.of(this::toNutsId, "PomId->NutsId")).build();
//    }

    public MavenMetadata parseMavenMetaData(InputStream metadataStream) {
        MavenMetadata s = new MavenMetadataParser().parseMavenMetaData(metadataStream);
        if (s == null) {
            return s;
        }
        for (Iterator<String> iterator = s.getVersions().iterator(); iterator.hasNext(); ) {
            String version = iterator.next();
            if (!s.getLatest().isEmpty() && NVersionComparator.ofMaven().compare(NVersion.of(version), NVersion.of(s.getLatest())) > 0) {
                iterator.remove();
            }
        }
        return s;
    }

    public NArtifactCall parseCall(String callString, String scriptName, String scriptContent) {
        if (callString == null) {
            return null;
        }
        NCmdLine cl = NCmdLine.of(callString, NShellFamily.BASH).expandSimpleOptions(false);
        NId callId = null;
        Map<String, String> callProps = new LinkedHashMap<>();
        List<String> callPropsAsArgs = new ArrayList<>();
        while (cl.hasNext() && cl.isNextOption()) {
            NArg a = cl.next().get();
            callPropsAsArgs.add(a.toString());
            if (a.isKeyValue()) {
                callProps.put(a.getStringKey().get(), a.getStringValue().get());
            } else {
                callProps.put(a.toString(), null);
            }
        }
        if (cl.hasNext()) {
            String callIdString = cl.next().get().toString();
            callId = NId.get(callIdString).orNull();
        }
        List<String> callArgs = cl.toStringList();
        if (callId != null) {
            return new DefaultNArtifactCall(callId, callArgs, scriptName, scriptContent);
        }
        //there is no callId, props are considered as args!
        if (!callPropsAsArgs.isEmpty()) {
            return new DefaultNArtifactCall(null, callPropsAsArgs, scriptName, scriptContent);
        }
        return null;
    }

    public static boolean isMavenSettingsRepository(NRepositorySpec options) {
        if (!"maven".equals(options.name())) {
            return false;
        }
        if (options.sourceModel() != null) {
            return false;
        }
        if (!NBlankable.isBlank(options.sourceLocation())) {
            if (!NBlankable.isBlank(options.sourceLocation())) {
                String n = options.sourceLocation().toString();
                if (!NBlankable.isBlank(n)) {
                    return "maven".equals(n)
                            || "maven@maven".equals(n)
                            || n.endsWith("=maven@maven");
                }
            }
        }
        return true;
    }
}
