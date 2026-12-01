/**
 * ====================================================================
 * Nuts : Network Updatable Things Service
 * (universal package manager)
 * <br>
 * is a new Open Source Package Manager to help install packages
 * and libraries for runtime execution. Nuts is the ultimate companion for
 * maven (and other build managers) as it helps installing all package
 * dependencies at runtime. Nuts is not tied to java and is a good choice
 * to share shell scripts and other 'things' . Its based on an extensible
 * architecture to help supporting a large range of sub managers / repositories.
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
 * <br>
 * ====================================================================
 */
package net.thevpc.nuts.runtime.standalone.util.filters;

import net.thevpc.nuts.runtime.standalone.util.jclass.NJavaSdkUtils;
import net.thevpc.nuts.core.NConstants;
import net.thevpc.nuts.artifact.*;
import net.thevpc.nuts.core.NSession;
import net.thevpc.nuts.internal.rpi.NDefinitionFilterRPI;
import net.thevpc.nuts.platform.*;
import net.thevpc.nuts.util.NBlankable;
import net.thevpc.nuts.ext.NExtensionInformation;
import net.thevpc.nuts.spi.base.NPredicateBase;
import net.thevpc.nuts.util.NSimplifiable;
import net.thevpc.nuts.util.*;

import java.lang.reflect.Array;
import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * @author thevpc
 */
public class CoreFilterUtils {
    private static int andInts(Boolean a, Boolean b) {
        if (a == null && b == null) {
            return 0;
        } else if (a == null) {
            return b ? 1 : -1;
        } else if (b == null) {
            return a ? 1 : -1;
        } else if (a.equals(b)) {
            return a ? 1 : -1;
        } else {
            return 2;
        }
    }

    private static int orInts(Boolean a, Boolean b) {
        if (a == null && b == null) {
            return 0;
        } else if (a == null) {
            return b ? 1 : -1;
        } else if (b == null) {
            return a ? 1 : -1;
        } else if (a.equals(b)) {
            return a ? 1 : -1;
        } else {
            return 0;
        }
    }

    public static <T extends NFilter> T[]
    getTopLevelFilters(NFilter idFilter, Class<T> clazz) {
        return getTopLevelFilters(idFilter).stream()
                .map(x -> NFilters.of().as(clazz, x))
                .toArray(value -> (T[]) Array.newInstance(clazz, value));
    }

    public static List<NFilter> getTopLevelFilters(NFilter idFilter) {
        if (idFilter == null) {
            return Collections.emptyList();
        }
        if (idFilter.filterOp() == NFilterOp.AND) {
            return idFilter.subFilters();
        }
        return Collections.singletonList(idFilter);
    }


    public static NDefinitionFilter createNutsDefinitionFilter(String arch, String os, String osDist, String
            platform, String desktopEnv) {
        NDefinitionFilterRPI d = NDefinitionFilterRPI.of();
        return d.byArch(arch)
                .and(d.byOs(os))
                .and(d.byOsDist(osDist))
                .and(d.byPlatform(platform))
                .and(d.byDesktopEnvironment(desktopEnv))
                ;
    }

    public static NDefinitionFilter createNutsDefinitionFilter(Map<String, String> faceMap) {
        return createNutsDefinitionFilter(
                faceMap == null ? null : faceMap.get(NConstants.IdProperties.ARCH),
                faceMap == null ? null : faceMap.get(NConstants.IdProperties.OS),
                faceMap == null ? null : faceMap.get(NConstants.IdProperties.OS_DIST),
                faceMap == null ? null : faceMap.get(NConstants.IdProperties.PLATFORM),
                faceMap == null ? null : faceMap.get(NConstants.IdProperties.DESKTOP)
        );
    }



    public static List<NExtensionInformation> filterNutsExtensionInfoByLatestVersion
            (List<NExtensionInformation> base) {
        LinkedHashMap<String, NExtensionInformation> valid = new LinkedHashMap<>();
        for (NExtensionInformation n : base) {
            NExtensionInformation old = valid.get(n.id().shortName());
            if (old == null || old.id().version().compareTo(n.id().version()) < 0) {
                valid.put(n.id().shortName(), n);
            }
        }
        return new ArrayList<>(valid.values());
    }

    public static List<NId> filterNutsIdByLatestVersion(List<NId> base) {
        LinkedHashMap<String, NId> valid = new LinkedHashMap<>();
        for (NId n : base) {
            NId old = valid.get(n.shortName());
            if (old == null || old.version().compareTo(n.version()) < 0) {
                valid.put(n.shortName(), n);
            }
        }
        return new ArrayList<>(valid.values());
    }

    public static boolean matchesPackaging(String packaging, NDescriptor desc) {
        if (NBlankable.isBlank(packaging)) {
            return true;
        }
        if (NBlankable.isBlank(desc.packaging())) {
            return true;
        }
        NId _v = NId.get(packaging).orNull();
        NId _v2 = NId.get(desc.packaging()).orNull();
        if (_v == null || _v2 == null) {
            return _v == _v2;
        }
        if (_v.equalsShortId(_v2)) {
            if (_v.version().toFilter().acceptVersion(_v2.version())) {
                return true;
            }
        }
        return false;
    }

    public static boolean acceptDependency(NDependency dep) {
        if (CoreFilterUtils.acceptCondition(dep.condition(), false)) {
            // fast reject jfx dependencies with different environment defined by classifier!
            if (dep.groupId().equals("org.openjfx") && dep.artifactId().startsWith("javafx")) {
                String c = NStringUtils.strip(dep.classifier());
                if (c.length() > 0) {
                    String[] a = c.split("-");
                    if (a.length > 0) {
                        NOsFamily o = NOsFamily.parse(a[0]).orNull();
                        if (o != null) {
                            if (o != NEnv.of().osFamily()) {
                                return false;
                            }
                        }
                        if (a.length > 1) {
                            NArchFamily af = NArchFamily.parse(a[1]).orNull();
                            if (af != null) {
                                if (af != NEnv.of().archFamily()) {
                                    return false;
                                }
                            }
                        }
                    }
                }
            }
            return true;
        }
        return false;
    }

    public static boolean matchAny(List<String> all, Function<String, Boolean> accepter) {
        boolean someFalse = false;
        if (all != null) {
            for (String s : all) {
                if (NBlankable.isBlank(s)) {
                    if (accepter.apply(s)) {
                        return true;
                    } else {
                        someFalse = true;
                    }
                }
            }
        }
        return !someFalse;
    }

    public static boolean acceptCondition(NEnvCondition envCond, NEnvCondition cond2) {
        if (envCond == null || envCond.isBlank()) {
            return true;
        }
        if (cond2 == null || cond2.isBlank()) {
            return true;
        }
        if (!matchAny(cond2.arch(), s -> matchesArch(s, envCond.arch()))) {
            return false;
        }
        if (!matchAny(cond2.os(), s -> matchesOs(s, envCond.os()))) {
            return false;
        }
        if (!matchAny(cond2.osDist(), s -> matchesOsDist(s, envCond.osDist()))) {
            return false;
        }
        if (!matchAny(cond2.platform(), s -> matchesOsDist(s, envCond.platform()))) {
            return false;
        }
        if (!matchAny(cond2.desktopEnvironment(), s -> matchesOsDist(s, envCond.desktopEnvironment()))) {
            return false;
        }
        if (!matchesProperties(
                envCond.properties(), cond2.properties()
        )) {
            return false;
        }
        return true;
    }

    public static boolean acceptCondition(NEnvCondition envCond, boolean currentVMOnLy) {
        if (envCond == null || envCond.isBlank()) {
            return true;
        }
        NEnv env = NEnv.of();
        if (!matchesArch(
                env.archFamily().id(),
                envCond.arch()
        )) {
            return false;
        }
        if (!matchesOs(
                env.osFamily().id(),
                envCond.os()
        )) {
            return false;
        }
        if (!matchesOsDist(
                env.osDist().toString(),
                envCond.osDist()
        )) {
            return false;
        }
        if (currentVMOnLy) {
            if (!matchesPlatform(
                    env.java().toString(),
                    envCond.platform()
            )) {
                return false;
            }
        } else {
            if (!matchesPlatform(
                    NRuntimeDistributionManager.of().findRuntimeDistributions().toList(),
                    envCond.platform()
            )) {
                return false;
            }
        }

        if (!matchesDesktopEnvironment(
                env.desktopEnvironments(),
                envCond.desktopEnvironment()
        )) {
            return false;
        }
        if (!matchesProperties(
                envCond.properties()
        )) {
            return false;
        }
        return true;
    }

    private static boolean matchesProperties(Map<String, String> props) {
        for (Map.Entry<String, String> kv : props.entrySet()) {
            if (!matchesProperty(kv.getKey(), kv.getValue())) {
                return false;
            }
        }
        return true;
    }

    private static boolean matchesProperties(Map<String, String> props, Map<String, String> others) {
        for (Map.Entry<String, String> kv : props.entrySet()) {
            if (!matchesProperty(kv.getKey(), kv.getValue(), x -> {
                String u = others.get(x);
                if (u != null) {
                    return u;
                }
                return System.getProperty(x);
            })) {
                return false;
            }
        }
        return true;
    }

    private static boolean matchesProperty(String k, String expected) {
        return matchesProperty(k, expected, x -> {
            Object u = NSession.of().getProperty(x).orNull();
            if (u != null) {
                return String.valueOf(u);
            }
            return System.getProperty(x);
        });
    }

    private static boolean matchesProperty(String k, String expected, Function<String, String> props) {
        //maven always checks System Props
        String f = props.apply(k);
        if (expected == null) {
            return f != null;
        }
        expected = NStringUtils.strip(expected);
        f = NStringUtils.strip(f);
        if (expected.startsWith("!")) {
            expected = expected.substring(1).trim();
            return !expected.equals(f);
        }
        return expected.equals(f);
    }


    public static boolean matchesArch(String current, Collection<String> allConds) {
        if (NBlankable.isBlank(current)) {
            return true;
        }
        NId currentId = NId.get(current).get();
        if (allConds != null && allConds.size() > 0) {
            for (String cond : allConds) {
                if (NBlankable.isBlank(cond)) {
                    return true;
                }
                NId idCond = NId.get(cond).get();
                NArchFamily w = NArchFamily.parse(idCond.artifactId()).orNull();
                if (w != null) {
                    idCond = idCond.builder().artifactId(w.id()).build();
                }
                if (idCond.equalsShortId(currentId)) {
                    if (idCond.version().toFilter().acceptVersion(currentId.version())) {
                        return true;
                    }
                }
            }
            return false;
        } else {
            return true;
        }
    }

    public static boolean matchesOs(String os, Collection<String> allConds) {
        if (NBlankable.isBlank(os)) {
            return true;
        }
        NId currentId = NId.get(os).get();
        if (allConds != null && allConds.size() > 0) {
            for (String cond : allConds) {
                if (NBlankable.isBlank(cond)) {
                    return true;
                }
                NId condId = NId.get(cond).get();
                NOsFamily w = NOsFamily.parse(condId.artifactId()).orNull();
                if (w != null) {
                    condId = condId.builder().artifactId(w.id()).build();
                }
                return condId.toAtLeast().toFilter().acceptId(currentId);
            }
            return false;
        } else {
            return true;
        }
    }

    public static boolean matchesOsDist(String current, Collection<String> allConditions) {
        if (NBlankable.isBlank(current)) {
            return true;
        }
        NId currentId = NId.get(current).get();
        if (allConditions != null && !allConditions.isEmpty()) {
            for (String cond : allConditions) {
                if (NBlankable.isBlank(cond)) {
                    return true;
                }
                NId condId = NId.get(cond).get();
                return condId.toAtLeast().toFilter().acceptId(currentId);
            }
            return false;
        } else {
            return true;
        }
    }

    public static <T> boolean matchesEnum(T current, Collection<T> allConditions) {
        if (NBlankable.isBlank(current)) {
            return true;
        }
        if (allConditions != null && !allConditions.isEmpty()) {
            for (T cond : allConditions) {
                if (NBlankable.isBlank(cond)) {
                    return true;
                }
                if(cond== current){
                    return true;
                }
            }
            return false;
        } else {
            return true;
        }
    }

    public static boolean matchesPlatform(Collection<NRuntimeDistribution> platforms, Collection<String> allCond) {
        if (allCond == null || allCond.isEmpty()) {
            return true;
        }
        for (NRuntimeDistribution platform : platforms) {
            NId id = platform.id();
            if (id != null) {
                if (matchesPlatform(id.toString(), allCond)) {
                    return true;
                }
            }
        }
        return false;
    }

    public static boolean matchesPlatform(String current, Collection<String> allConds) {
        if (NBlankable.isBlank(current)) {
            return true;
        }
        NId currentId = NId.get(current).get();
        if (allConds != null && allConds.size() > 0) {
            for (String cond : allConds) {
                if (NBlankable.isBlank(cond)) {
                    return true;
                }
                NId condId = NId.get(cond).get();
                NRuntimeDistributionFamily w = NRuntimeDistributionFamily.parse(condId.artifactId()).orNull();
                if (w != null) {
                    condId = condId.builder().artifactId(w.id()).build();
                }
                if (w == NRuntimeDistributionFamily.JAVA && NJavaSdkUtils.isJava(currentId)) {
                    if (NJavaSdkUtils.javaVersionRequirement(condId.version()).test(currentId.version())) {
                        return true;
                    }
                } else if (condId.toAtLeast().toFilter().acceptId(currentId)) {
                    return true;
                }
            }
            return false;
        } else {
            return true;
        }
    }

    public static boolean matchesDesktopEnvironment(Collection<NId> platforms, Collection<String> allConds) {
        for (NId platform : platforms) {
            if (matchesDesktopEnvironment(platform.toString(), allConds)) {
                return true;
            }
        }
        return false;
    }

    public static boolean matchesDesktopEnvironment(String current, Collection<String> allConds) {
        if (NBlankable.isBlank(current)) {
            return true;
        }
        NId currentId = NId.get(current).get();
        if (allConds != null && allConds.size() > 0) {
            for (String cond : allConds) {
                if (NBlankable.isBlank(cond)) {
                    return true;
                }
                NId condId = NId.get(cond).get();
                NDesktopEnvironmentFamily w = NDesktopEnvironmentFamily.parse(condId.artifactId()).orNull();
                if (w != null) {
                    condId = condId.builder().artifactId(w.id()).build();
                }
                return condId.toAtLeast().toFilter().acceptId(currentId);
            }
            return false;
        } else {
            return true;
        }
    }

    public static boolean matchesEnv(String arch, String os, String dist, String platform, String de, NEnvCondition
            desc) {
        if (!matchesArch(arch, desc.arch())) {
            return false;
        }
        if (!matchesOs(os, desc.os())) {
            return false;
        }
        if (!matchesOsDist(dist, desc.osDist())) {
            return false;
        }
        if (!matchesPlatform(platform, desc.platform())) {
            return false;
        }
        if (!matchesDesktopEnvironment(de, desc.desktopEnvironment())) {
            return false;
        }
        return true;
    }

    public static List<NDependency> filterDependencies(NId from, List<NDependency> d0, NDependencyFilter
            dependencyFilter) {
        if (dependencyFilter == null) {
            return d0;
        }
        List<NDependency> r = new ArrayList<>(d0.size());
        for (NDependency nutsDependency : d0) {
            if (dependencyFilter.acceptDependency(nutsDependency, from)) {
                r.add(nutsDependency);
            }
        }
        return r;
    }

    public static boolean matchesSimpleNameStaticVersion(NId id, NId pattern) {
        if (pattern == null) {
            return id == null;
        }
        if (id == null) {
            return false;
        }
        if (pattern.version().isBlank()) {
            return pattern.shortName().equals(id.shortName());
        }
        return pattern.longName().equals(id.longName());
    }

    public static boolean acceptClassifier(NIdLocation location, String classifier) {
        if (location == null) {
            return false;
        }
        String c0 = NStringUtils.strip(classifier);
        String c1 = NStringUtils.strip(location.classifier());
        return c0.equals(c1);
    }

    public static Map<String, String> toMap(NEnvCondition condition) {
        LinkedHashMap<String, String> m = new LinkedHashMap<>();
        String s = condition.arch().stream().map(NStringUtils::strip).filter(x -> !x.isEmpty()).collect(Collectors.joining(","));
        if (!NBlankable.isBlank(s)) {
            m.put(NConstants.IdProperties.ARCH, s);
        }
        s = condition.os().stream().map(NStringUtils::strip).filter(x -> !x.isEmpty()).collect(Collectors.joining(","));
        if (!NBlankable.isBlank(s)) {
            m.put(NConstants.IdProperties.OS, s);
        }
        s = condition.osDist().stream().map(NStringUtils::strip).filter(x -> !x.isEmpty()).collect(Collectors.joining(","));
        if (!NBlankable.isBlank(s)) {
            m.put(NConstants.IdProperties.OS_DIST, s);
        }
        s = String.join(",", condition.platform());
        if (!NBlankable.isBlank(s)) {
            m.put(NConstants.IdProperties.PLATFORM, s);
        }
        s = condition.desktopEnvironment().stream().map(NStringUtils::strip).filter(x -> !x.isEmpty()).collect(Collectors.joining(","));
        if (!NBlankable.isBlank(s)) {
            m.put(NConstants.IdProperties.DESKTOP, s);
        }
        s = condition.profiles().stream().map(NStringUtils::strip).filter(x -> !x.isEmpty()).collect(Collectors.joining(","));
        if (!NBlankable.isBlank(s)) {
            m.put(NConstants.IdProperties.PROFILE, s);
        }
        Map<String, String> properties = condition.properties();
        if (!properties.isEmpty()) {
            m.put(NConstants.IdProperties.CONDITIONAL_PROPERTIES, NStringMapFormat.COMMA_FORMAT.format(properties));
        }
        return m;
    }

    public static <T extends NFilter> T simplifyFilterOr(Class<T> cls, T base, NFilter... all) {
        if (all.length == 0) {
            return NFilters.of().always(cls);
        }
        if (all.length == 1) {
            return (T) all[0].simplify();
        }
        Set<T> all2 = new LinkedHashSet<>();
        boolean updates = false;
        boolean someFalse = false;
        for (NFilter t : all) {
            T t2 = t == null ? null : (T) t.simplify();
            if (t2 != null) {
                switch (t2.filterOp()) {
                    case TRUE: {
                        return NFilters.of().always(cls);
                    }
                    case FALSE: {
                        someFalse = true;
                        break;
                    }
                    default: {
                        if (t2 != t) {
                            updates = true;
                        }
                        all2.add(t2);
                    }
                }
            } else {
                updates = true;
            }
        }
        if (all2.isEmpty()) {
            if (someFalse) {
                return NFilters.of().never(cls);
            }
            return NFilters.of().always(cls);
        }
        if (all2.size() == 1) {
            return all2.stream().findFirst().get();
        }
        if (!updates) {
            return base;
        }
        return NFilters.of().any(cls, all2.toArray((T[]) Array.newInstance(cls, 0)));
    }

    public static <T extends NFilter> T simplifyFilterAnd(Class<T> cls, T base, NFilter... all) {
        if (all.length == 0) {
            return NFilters.of().always(cls);
        }
        if (all.length == 1) {
            return (T) all[0].simplify();
        }
        Set<T> all2 = new LinkedHashSet<>();
        boolean updates = false;
        for (NFilter t : all) {
            T t2 = t == null ? null : (T) t.simplify();
            if (t2 != null) {
                switch (t2.filterOp()) {
                    case FALSE: {
                        return NFilters.of().never(cls);
                    }
                    case TRUE: {
                        updates = true;
                        break;
                    }
                    default: {
                        if (t2 != t) {
                            updates = true;
                        }
                        all2.add(t2);
                    }
                }
            } else {
                updates = true;
            }
        }
        if (all2.isEmpty()) {
            return NFilters.of().always(cls);
        }
        if (all2.size() == 1) {
            return all2.stream().findFirst().get();
        }
        if (!updates) {
            return base;
        }
        return NFilters.of().all(cls, all2.toArray((T[]) Array.newInstance(cls, 0)));
    }

    public static <T extends NFilter> T simplifyFilterNone(Class<T> cls, T base, NFilter... all) {
        if (all.length == 0) {
            return NFilters.of().always(cls);
        }
        List<T> all2 = new ArrayList<>();
        boolean updates = false;
        for (NFilter t : all) {
            T t2 = t == null ? null : (T) t.simplify();
            if (t2 != null) {
                switch (t2.filterOp()) {
                    case TRUE: {
                        return NFilters.of().never(cls);
                    }
                    case FALSE: {
                        updates = true;
                        break;
                    }
                    default: {
                        if (t2 != t) {
                            updates = true;
                        }
                        all2.add(t2);
                    }
                }
            } else {
                updates = true;
            }
        }
        if (all2.size() == 0) {
            return NFilters.of().always(cls);
        }
        if (!updates) {
            return base;
        }
        return NFilters.of().none(cls, all2.toArray((T[]) Array.newInstance(cls, 0)));
    }

    public static <T> T simplify(T any) {
        if (any == null) {
            return null;
        }
        if (any instanceof NSimplifiable) {
            return ((NSimplifiable<T>) any).simplify();
        }
        return any;
    }

    public static <T> T[] simplifyAndShrink(Class<T> cls, T... any) {
        List<T> all = new ArrayList<>();
        boolean updates = false;
        for (T t : any) {
            T t2 = simplify(t);
            if (t2 != null) {
                if (t2 != t) {
                    updates = true;
                }
                all.add(t2);
            } else {
                updates = true;
            }
        }
        if (!updates) {
            return null;
        }
        return all.toArray((T[]) Array.newInstance(cls, 0));
    }

    public static <T extends NFilter> T[] simplifyAndShrinkFilters(Class<T> cls, Predicate<T> onRemove, T... any) {
        List<T> all = new ArrayList<>();
        boolean updates = false;
        for (T t : any) {
            T t2 = t == null ? null : (T) t.simplify();
            if (t2 != null) {
                if (onRemove != null && onRemove.test(t2)) {
                    updates = true;
                } else {
                    if (t2 != t) {
                        updates = true;
                    }
                    all.add(t2);
                }
            } else {
                updates = true;
            }
        }
        if (!updates) {
            return null;
        }
        return all.toArray((T[]) Array.newInstance(cls, 0));
    }

    private static class NIdFilterToPredicate extends NPredicateBase<NId> {
        private final NIdFilter t;

        public NIdFilterToPredicate(NIdFilter t) {
            this.t = t;
        }

        @Override
        public boolean test(NId value) {
            return t.acceptId(value);
        }

        @Override
        public int hashCode() {
            return Objects.hash(t);
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (o == null || getClass() != o.getClass()) return false;
            NIdFilterToPredicate that = (NIdFilterToPredicate) o;
            return Objects.equals(t, that.t) ;
        }

        @Override
        public String toString() {
            return t.toString();
        }
    }
}
