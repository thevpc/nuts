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
 * <br>
 * ====================================================================
 */
package net.thevpc.nuts.runtime.standalone.platform;

import net.thevpc.nuts.artifact.NEnvCondition;
import net.thevpc.nuts.artifact.NId;
import net.thevpc.nuts.artifact.NIdBuilder;
import net.thevpc.nuts.command.NExec;
import net.thevpc.nuts.io.NErr;
import net.thevpc.nuts.io.NIOUtils;
import net.thevpc.nuts.io.NTerminal;
import net.thevpc.nuts.log.NLog;
import net.thevpc.nuts.platform.NEnv;
import net.thevpc.nuts.runtime.standalone.util.CoreStringUtils;
import net.thevpc.nuts.runtime.standalone.util.filters.CoreFilterUtils;
import net.thevpc.nuts.text.NMsg;
import net.thevpc.nuts.time.NDuration;
import net.thevpc.nuts.util.*;
import net.thevpc.nuts.platform.NOsFamily;

import java.io.*;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Created by vpc on 5/16/17.
 */
public class CorePlatformUtils {

    public static final boolean SUPPORTS_UTF_ENCODING;
    public static boolean IS_CYGWIN =
            System.getenv("PWD") != null
                    && System.getenv("PWD").startsWith("/")
                    && !"cygwin".equals(System.getenv("TERM"));
    public static boolean IS_MINGW_XTERM =
            System.getenv("MSYSTEM") != null
                    && System.getenv("MSYSTEM").startsWith("MINGW")
                    && "xterm".equals(System.getenv("TERM"));
    /**
     * The distribution probe reads files and may start processes: run it once, even when several threads ask at
     * the same time, with a safe publication. (The previous lazy static was a plain unsynchronized field, copied
     * in four branches.) The holder idiom is used rather than a Nuts once-value on purpose: this class is used
     * while the workspace is still booting, when the concurrent primitives do not exist yet.
     */
    private static final class OsDistHolder {
        static final Map<String, String> VALUE = probe();

        private static Map<String, String> probe() {
            try {
                return getOsDistMapLinux();
            } catch (RuntimeException ex) {
                return new HashMap<>();
            }
        }
    }

    public static class JdkVersionAndReleaseDate {
        private final int version;
        private final LocalDate releaseDate;

        public JdkVersionAndReleaseDate(int version, LocalDate releaseDate) {
            this.version = version;
            this.releaseDate = releaseDate;
        }

        public int majorVersion() {
            return version;
        }

        public LocalDate releaseDate() {
            return releaseDate;
        }
    }

    public static List<JdkVersionAndReleaseDate> JAVA_LTS_RELEASES = Arrays.asList(
            new JdkVersionAndReleaseDate(8, LocalDate.of(2014, 3, 18)),
            new JdkVersionAndReleaseDate(11, LocalDate.of(2018, 9, 25)),
            new JdkVersionAndReleaseDate(17, LocalDate.of(2021, 9, 14)),
            new JdkVersionAndReleaseDate(21, LocalDate.of(2023, 9, 19)),
            new JdkVersionAndReleaseDate(25, LocalDate.of(2025, 9, 16))
    );

    static {
//        SUPPORTED_ARCH_ALIASES.put("i386", "x86");
        boolean _e = new String("ø".getBytes()).equals("ø");
        if (_e) {
            switch (NOsFamily.current()) {
                case LINUX:
                case MACOS: {
                    //okkay
                    break;
                }
                case WINDOWS: {
                    if (CorePlatformUtils.IS_CYGWIN || CorePlatformUtils.IS_MINGW_XTERM) {
                        //okkay
                    } else {
                        _e = false;
                    }
                }
                case UNIX:
                case UNKNOWN:
                default: {
                    _e = false;
                }
            }
        }
        SUPPORTS_UTF_ENCODING = _e;
    }

    private static String buildUnixOsNameAndVersion(String name) {
        Map<String, String> m = getOsDistMap();
        String v = m.get("osVersion");
        if (NBlankable.isBlank(v)) {
            return name;
        }
        return name + "#" + v;
    }

    public static Map<String, String> getOsDistMap() {
        String property = System.getProperty("os.name").toLowerCase();
        if (property.startsWith("linux")) {
            return Collections.unmodifiableMap(OsDistHolder.VALUE);
        }
        if (property.startsWith("mac")) {
            return Collections.unmodifiableMap(OsDistHolder.VALUE);
        }
        if (property.startsWith("sunos")) {
            return Collections.unmodifiableMap(OsDistHolder.VALUE);
        }
        if (property.startsWith("freebsd")) {
            return Collections.unmodifiableMap(OsDistHolder.VALUE);
        }
        return new HashMap<>();
    }


    /**
     * this is inspired from
     * http://stackoverflow.com/questions/15018474/getting-linux-distro-from-java
     * thanks to //PbxMan//
     *
     * @return os distribution map including keys distId, distName, distVersion,osVersion
     */
    public static Map<String, String> getOsDistMapLinux() {
        File dir = new File("/etc/");
        List<File> fileList = new ArrayList<>();
        if (dir.exists()) {
            File[] a = dir.listFiles((File dir1, String filename) -> filename.endsWith("-release"));
            if (a != null) {
                fileList.addAll(Arrays.asList(a));
            }
        }
        File fileVersion = new File("/proc/version");
        if (fileVersion.exists()) {
            fileList.add(fileVersion);
        }
        boolean wsl = false;
        String container = null;
        boolean kubernetes = false;
        String disId = null;
        String disName = null;
        String disVersion = null;
        String disVersionCodeName = null;
        String disLike = null;
        File linuxOsrelease = new File("/proc/sys/kernel/osrelease");
        StringBuilder osVersion = new StringBuilder();
        if (linuxOsrelease.isFile()) {
            String strLine = null;
            try (BufferedReader myReader = new BufferedReader(new FileReader(linuxOsrelease))) {
                while ((strLine = myReader.readLine()) != null) {
                    osVersion.append(strLine).append("\n");
                }
            } catch (IOException e) {
                //ignore
            }
        }
        if (osVersion.toString().trim().isEmpty()) {
            CoreStringUtils.clear(osVersion);
            try {
                osVersion.append(
                        NExec.of().system()
                                .command("uname", "-r")
                                .sleepDuration(NDuration.ofMillis(50))
                                .grabbedAll()
                );
            } catch (Exception e) {
                NLog.of(CorePlatformUtils.class).log(NMsg.ofC("failed to run \"uname -a\" : %s", e).asFinestFail(e));
            }
        }
//prints all the version-related files
        for (File f : fileList) {
            try {
                try (BufferedReader myReader = new BufferedReader(new FileReader(f))) {
                    String strLine = null;
                    while ((strLine = myReader.readLine()) != null) {
                        strLine = strLine.trim();
                        if (!strLine.startsWith("#") && strLine.contains("=")) {
                            int i = strLine.indexOf('=');
                            String n = strLine.substring(0, i);
                            String v = strLine.substring(i + 1);
                            if (v.toLowerCase().contains("microsoft") || v.toLowerCase().contains("wsl")) {
                                wsl = true;
                            }
                            switch (n) {
                                case "ID":
                                case "DISTRIB_ID": {
                                    if (v.startsWith("\"")) {
                                        v = v.substring(1, v.length() - 1);
                                    }
                                    disId = v;
                                    break;
                                }
                                case "ID_LIKE": {
                                    if (v.startsWith("\"")) {
                                        v = v.substring(1, v.length() - 1);
                                    }
                                    disLike = v;
                                    break;
                                }
                                case "VERSION_CODENAME": {
                                    if (v.startsWith("\"")) {
                                        v = v.substring(1, v.length() - 1);
                                    }
                                    disVersionCodeName = v;
                                    break;
                                }
                                case "VERSION_ID":
                                case "DISTRIB_RELEASE":
                                    if (v.startsWith("\"")) {
                                        v = v.substring(1, v.length() - 1);
                                    }
                                    disVersion = v;
                                    break;
                                case "PRETTY_NAME":
                                    if (v.startsWith("\"")) {
                                        v = v.substring(1, v.length() - 1);
                                    }
                                    disName = v;
                                    break;
                            }
                            if (!NBlankable.isBlank(disVersion) && !NBlankable.isBlank(disName) && !NBlankable.isBlank(disId)) {
                                break;
                            }
                        }
                    }
                }
            } catch (Exception e) {
                NErr.println(NMsg.ofC("error: %s", CoreStringUtils.exceptionToMessage(e)));
            }
        }

        if (new File("/run/.containerenv").isFile()) {
            container = "true";
        }
        if (new File("/proc/1/cgroup").exists()) {
            try {
                String cgroup = NIOUtils.readString(new File("/proc/1/cgroup"));
                if (!NBlankable.isBlank(cgroup)) {
                    String s = cgroup.toLowerCase();
                    if (s.contains("docker")) {
                        container = "docker";
                    } else if (s.contains("kubepods")) {
                        container = "kubepods";
                    } else if (s.contains("containerd")) {
                        container = "containerd";
                    }
                }
            } catch (Exception ex) {
                //return false;
            }
        }

        try (BufferedReader br = Files.newBufferedReader(Paths.get("/proc/self/mountinfo"))) {
            String rootFsLine = br.lines()
                    .filter(l -> l.endsWith(" / rw") || l.contains(" / "))
                    .findFirst().orElse("");
            if (rootFsLine.contains(" - overlay ") &&
                    (rootFsLine.contains("/var/lib/docker") ||
                            rootFsLine.contains("/containerd") ||
                            rootFsLine.contains("/kubepods"))) {
                if (rootFsLine.contains("/var/lib/docker")) {
                    container = "docker";
                } else if (rootFsLine.contains("/containerd")) {
                    container = "containerd";
                } else if (rootFsLine.contains("/kubepods")) {
                    container = "kubepods";
                } else {
                    container = "unknown";
                }
            }
        } catch (IOException ignored) {

        }

        boolean ssh = !NBlankable.isBlank(NEnv.of().getEnv("SSH_CONNECTION").orElse(""))
                || !NBlankable.isBlank(NEnv.of().getEnv("SSH_CLIENT").orElse(""));
        kubernetes = !NBlankable.isBlank(NEnv.of().getEnv("KUBERNETES_SERVICE_HOST").orElse(""));

        Map<String, String> m = new HashMap<>();
        m.put("distId", disId);
        m.put("distName", disName);
        m.put("distVersion", disVersion);
        m.put("osVersion", osVersion.toString().trim());
        if (wsl) {
            m.put("wsl", "true");
        }
        if (container != null) {
            m.put("container", "container");
        }
        if (disLike != null) {
            m.put("like", NStringUtils.strip(disLike));
        }
        if (disVersionCodeName != null) {
            m.put("codename", NStringUtils.strip(disVersionCodeName));
        }
        if (kubernetes) {
            m.put("kubernetes", "true");
        }
        if (ssh) {
            m.put("ssh", "true");
        }
        return m;
    }

    public static NId getPlatformOsDist() {
        String osInfo = getPlatformOs();
        if (osInfo.startsWith("linux")) {
            Map<String, String> m = getOsDistMap();
            String distId = m.get("distId");
            String distVersion = m.get("distVersion");
            String like = m.get("like");
            String codename = m.get("codename");
            if (!NBlankable.isBlank(distId)) {
                return NIdBuilder.of(null, distId).version(distVersion).setProperty("like", like).setProperty("codename", codename).build();
            }
        }
        return null;
    }

    /**
     * https://en.wikipedia.org/wiki/List_of_Microsoft_Windows_versions
     *
     * @return platform os name
     */
    public static String getPlatformOs() {
        String property = System.getProperty("os.name").toLowerCase();
        if (property.startsWith("linux")) {
            return buildUnixOsNameAndVersion("linux");
        }
        if (property.startsWith("win")) {
            if (property.startsWith("windows 10")) {
                return "windows#10";
            }
            if (property.startsWith("windows 8.1")) {
                return "windows#6.3";
            }
            if (property.startsWith("windows 8")) {
                return "windows#6.2";
            }
            if (property.startsWith("windows 7")) {
                return "windows#6.1";
            }
            if (property.startsWith("windows vista")) {
                return "windows#6";
            }
            if (property.startsWith("windows xp pro")) {
                return "windows#5.2";
            }
            if (property.startsWith("windows xp")) {
                return "windows#5.1";
            }
            return "windows";
        }
        if (property.startsWith("mac")) {
            if (property.startsWith("mac os x") || property.startsWith("macosx")) {
                return "macos#10";
            }
            return buildUnixOsNameAndVersion("macos");
        }
        if (property.startsWith("sunos") || property.startsWith("solaris")) {
            return buildUnixOsNameAndVersion("sunos");
        }
        if (property.startsWith("zos")) {
            return buildUnixOsNameAndVersion("zos");
        }
        if (property.startsWith("freebsd")) {
            return buildUnixOsNameAndVersion("freebsd");
        }
        if (property.startsWith("openbsd")) {
            return buildUnixOsNameAndVersion("openbsd");
        }
        if (property.startsWith("netbsd")) {
            return buildUnixOsNameAndVersion("netbsd");
        }
        if (property.startsWith("aix")) {
            return buildUnixOsNameAndVersion("aix");
        }
        if (property.startsWith("hpux")) {
            return buildUnixOsNameAndVersion("hpux");
        }
        if (property.startsWith("os400") && property.length() <= 5 || !Character.isDigit(property.charAt(5))) {
            return buildUnixOsNameAndVersion("os400");
        }
        return "unknown";
//        return property;
    }


    public static boolean checkAcceptCondition(NEnvCondition condition, boolean currentVM) {
        if (!CoreFilterUtils.acceptCondition(condition, currentVM)) {
            throw new NIllegalArgumentException(NMsg.ofC("environment %s is rejected by %s", currentVM, condition));
        }
        return true;
    }

    public static boolean isLoadedClassPath(File file, ClassLoader classLoader, NTerminal terminal) {
        try {
            if (file != null) {
                ZipFile zipFile = null;
                try {
                    zipFile = new ZipFile(file);
                    Enumeration<? extends ZipEntry> entries = zipFile.entries();

                    while (entries.hasMoreElements()) {
                        ZipEntry zipEntry = entries.nextElement();
                        String zname = zipEntry.getName();
                        if (!zname.endsWith("/") && zname.endsWith(".class") && !zname.contains("$")) {
                            String clz = zname.substring(0, zname.length() - 6).replace('/', '.');
                            try {
                                Class<?> aClass = (classLoader == null ? Thread.currentThread().getContextClassLoader() : classLoader).loadClass(clz);
                                if (terminal != null) {
                                    terminal.out().println(NMsg.ofC("loaded %s from %s", aClass, file));
                                }
                                return true;
                            } catch (ClassNotFoundException e) {
                                // this class is not visible to the given loader: keep
                                // scanning, another entry may still be loadable
                            }
                        }
                    }
                } finally {
                    if (zipFile != null) {
                        try {
                            zipFile.close();
                        } catch (IOException e) {
                            //ignore;
                        }
                    }
                }

            }
        } catch (IOException e) {
            return false;
        }
        return false;
    }

    public static <T> T runWithinLoader(Callable<T> callable, ClassLoader loader) {
        NRef<T> ref = NRef.ofNull();
        Thread thread = new Thread(() -> {
            try {
                ref.set(callable.call());
            } catch (RuntimeException ex) {
                throw ex;
            } catch (Exception ex) {
                throw new NException(NMsg.ofP("run with loader failed"), ex);
            }
        }, "RunWithinLoader");
        thread.setContextClassLoader(loader);
        thread.start();
        try {
            thread.join();
        } catch (InterruptedException ex) {
            throw new NException(NMsg.ofP("run with loader failed"), ex);
        }
        return ref.get();
    }

    public static String getPackageName(String cn) {
        int i = cn.lastIndexOf('.');
        if (i >= 0) {
            return cn.substring(0, i);
        }
        return "";
    }

    public static String getSimpleClassName(String cn) {
        int i = cn.lastIndexOf('.');
        if (i >= 0) {
            return cn.substring(i + 1);
        }
        return cn;
    }


    public static List<Class> resolveInterfacesDeclaringNoArgMethod(String methodName, Class declaringClass) {
        List<Class> acceptableInterfaces = new ArrayList<>();
        resolveInterfacesDeclaringNoArgMethod(methodName, declaringClass, acceptableInterfaces, new HashSet<>());
        return acceptableInterfaces;
    }

    public static void resolveInterfacesDeclaringNoArgMethod(String methodName, Class declaringClass, List<Class> acceptableInterfaces, Set<Class> visitedClasses) {
        if (declaringClass == null) {
            return;
        }
        if (visitedClasses.contains(declaringClass)) {
            return;
        }
        if (declaringClass.isInterface()) {
            Method mm = null;
            try {
                mm = declaringClass.getDeclaredMethod(methodName);
                int mod = mm.getModifiers();
                if (Modifier.isStatic(mod) || Modifier.isPrivate(mod)) {
                    mm = null;
                }
            } catch (Exception e) {
                //
            }
            if (mm != null) {
                acceptableInterfaces.add(declaringClass);
            }
            visitedClasses.add(declaringClass);
        }
        resolveInterfacesDeclaringNoArgMethod(methodName, declaringClass.getSuperclass(), acceptableInterfaces, visitedClasses);
        for (Class d : declaringClass.getInterfaces()) {
            resolveInterfacesDeclaringNoArgMethod(methodName, d, acceptableInterfaces, visitedClasses);
        }
    }
}
