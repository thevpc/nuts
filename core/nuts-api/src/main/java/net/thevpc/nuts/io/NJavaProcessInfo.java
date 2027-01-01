package net.thevpc.nuts.io;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** JVM launch details discovered for a Java process from its command line. */
public class NJavaProcessInfo {
    private final String mainClass;
    private final boolean jar;
    private final String version;
    private final String javaHome;
    private final List<String> jvmArgs;
    private final List<String> classPath;
    private final String appId;
    private final String appName;

    public NJavaProcessInfo(String mainClass, boolean jar, String version, String javaHome,
                            List<String> jvmArgs, List<String> classPath, String appId, String appName) {
        this.mainClass = mainClass == null ? "" : mainClass.trim();
        this.jar = jar;
        this.version = version == null ? "" : version.trim();
        this.javaHome = javaHome == null ? "" : javaHome.trim();
        this.jvmArgs = jvmArgs == null ? Collections.<String>emptyList()
                : Collections.unmodifiableList(new ArrayList<String>(jvmArgs));
        this.classPath = classPath == null ? Collections.<String>emptyList()
                : Collections.unmodifiableList(new ArrayList<String>(classPath));
        this.appId = appId == null ? "" : appId.trim();
        this.appName = appName == null ? "" : appName.trim();
    }

    public String mainClass() {
        return mainClass;
    }

    public boolean jar() {
        return jar;
    }

    public String version() {
        return version;
    }

    public String javaHome() {
        return javaHome;
    }

    public List<String> jvmArgs() {
        return jvmArgs;
    }

    public List<String> classPath() {
        return classPath;
    }

    public String appId() {
        return appId;
    }

    public String appName() {
        return appName;
    }

    public boolean hasAppId() {
        return !appId.isEmpty();
    }
}
