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
package net.thevpc.nuts.io;

import net.thevpc.nuts.util.NGetter;

import java.time.Instant;
import java.util.Set;

/**
 * System Process Information
 *
 * @app.category Base
 */
public interface NPsInfo {
    /**
     * Process Id in string representation
     *
     * @return Process Id in string representation
     */
    @NGetter
    String pid();

    /**
     * Parent process id, when reported by the platform.
     *
     * @return parent process id, or an empty string when unknown
     */
    @NGetter
    default String parentPid() {
        return "";
    }

    /**
     * Cumulative bytes received on sockets currently attributed to this
     * process, when per-process network accounting is enabled and supported.
     * Negative means unavailable.
     *
     * @return received bytes, or {@code -1} when unavailable
     */
    @NGetter
    default long networkReceivedBytes() {
        return -1;
    }

    /**
     * Cumulative bytes sent on sockets currently attributed to this process,
     * when per-process network accounting is enabled and supported. Negative
     * means unavailable.
     *
     * @return sent bytes, or {@code -1} when unavailable
     */
    @NGetter
    default long networkSentBytes() {
        return -1;
    }

    /**
     * GPU memory currently attributed to this process, when GPU process
     * accounting is enabled and supported. Negative means unavailable.
     *
     * @return GPU memory in bytes, or {@code -1} when unavailable
     */
    @NGetter
    default long gpuMemoryBytes() {
        return -1;
    }

    /**
     * JVM launch details when this is a Java process and inspection is enabled.
     *
     * @return Java process info, or {@code null} for non-Java processes
     */
    @NGetter
    default NJavaProcessInfo javaProcess() {
        return null;
    }

    /** Cumulative bytes read from storage by this process, or -1 when unavailable. */
    @NGetter
    default long diskReadBytes() {
        return -1;
    }

    /** Cumulative bytes written to storage by this process, or -1 when unavailable. */
    @NGetter
    default long diskWriteBytes() {
        return -1;
    }

    /** OS scheduling priority (for example Linux stat priority), or -1 when unavailable. */
    @NGetter
    default int priority() {
        return -1;
    }

    /** Nice value, or -1 when unavailable. */
    @NGetter
    default int niceValue() {
        return -1;
    }

    /** Number of threads in this process, or -1 when unavailable. */
    @NGetter
    default int threadCount() {
        return -1;
    }

    /** Executable path when known. */
    @NGetter
    default String executablePath() {
        return "";
    }

    /** Current working directory when known. */
    @NGetter
    default String workingDirectory() {
        return "";
    }

    /**
     * Linux cgroup path of the process, e.g.
     * {@code /user.slice/user-1000.slice/session-2.scope}.
     *
     * @return cgroup path, or empty string when unavailable
     */
    @NGetter
    default String cgroupPath() {
        return "";
    }

    /**
     * Systemd service/scope unit owning the process, when applicable.
     *
     * @return systemd unit, or empty string when unavailable
     */
    @NGetter
    default String systemdUnit() {
        return "";
    }

    /**
     * Container runtime of the process ({@code docker}, {@code podman},
     * {@code container}), when applicable.
     *
     * @return container runtime, or empty string
     */
    @NGetter
    default String containerRuntime() {
        return "";
    }

    /**
     * Container id prefix when the process runs inside a container.
     *
     * @return container id, or empty string
     */
    @NGetter
    default String containerId() {
        return "";
    }

    /**
     * Normalized service/container grouping label: {@code runtime:id} for
     * containers, the systemd unit for services/scopes, the fallback cgroup
     * leaf for other cgroups, or empty when cgroup information is unavailable.
     *
     * @return grouping label, or empty string
     */
    @NGetter
    default String serviceGroup() {
        String runtime = containerRuntime();
        String id = containerId();
        if (!runtime.isEmpty() && !id.isEmpty()) {
            return runtime + ":" + id;
        }
        String unit = systemdUnit();
        if (!unit.isEmpty()) {
            return unit.replaceFirst("^app-", "").replaceFirst("\\.scope$", "");
        }
        String path = cgroupPath();
        if (path.isEmpty() || "/".equals(path)) {
            return "";
        }
        int slash = path.lastIndexOf('/');
        return slash >= 0 && slash < path.length() - 1 ? path.substring(slash + 1) : path;
    }

    /**
     * Process Name.
     * This should represent Fully Qualified Java Main Class Name for java processes.
     *
     * @return Process Name or Java Class Name for Java Processes
     */
    @NGetter
    String name();

    /**
     * Status.
     *
     * @return status result
     */
    @NGetter
    NpsStatus status();

    /**
     * Type.
     *
     * @return type result
     */
    @NGetter
    NpsType type();

    /**
     * Status flags.
     *
     * @return status flags result
     */
    @NGetter
    Set<String> statusFlags();

    /**
     * Process Title / Window Title if available
     *
     * @return Process Title / Window Title if available
     */
    @NGetter
    String title();

    /**
     * Process command line
     *
     * @return Process command line
     */
    @NGetter
    String cmdLine();

    /**
     * Process parsed command line (when applicable)
     *
     * @return parsed Process command line
     */
    @NGetter
    String[] cmdLineArgs();

    /**
     * User.
     *
     * @return user result
     */
    @NGetter
    String user();

    /**
     * Percent cpu.
     *
     * @return percent cpu result
     */
    @NGetter
    double percentCpu();

    /**
     * Percent mem.
     *
     * @return percent mem result
     */
    @NGetter
    double percentMem();

    /**
     * Virtual memory size.
     *
     * @return virtual memory size result
     */
    @NGetter
    long virtualMemorySize();

    /**
     * Resident set size.
     *
     * @return resident set size result
     */
    @NGetter
    long residentSetSize();

    /**
     * Terminal.
     *
     * @return terminal result
     */
    @NGetter
    String terminal();

    /**
     * Start time.
     *
     * @return start time result
     */
    @NGetter
    Instant startTime();

    /**
     * Time.
     *
     * @return time result
     */
    @NGetter
    long time();
}
