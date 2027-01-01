package net.thevpc.nuts.io;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * On-demand process inspection result (open files, memory maps, sockets and
 * environment). Unlike {@link NPsInfo} fields this is meant to be requested
 * only when a user opens a process inspector, because reading these tables is
 * more expensive than one process-list sample.
 */
public final class NProcessDetails {
    private final String processId;
    private final boolean available;
    private final List<NProcessOpenFile> openFiles;
    private final List<NProcessMemoryMap> memoryMaps;
    private final List<NProcessSocket> sockets;
    private final Map<String, String> environment;

    public NProcessDetails(String processId, boolean available,
                           List<NProcessOpenFile> openFiles,
                           List<NProcessMemoryMap> memoryMaps,
                           List<NProcessSocket> sockets,
                           Map<String, String> environment) {
        this.processId = processId == null ? "" : processId;
        this.available = available;
        this.openFiles = openFiles == null ? Collections.<NProcessOpenFile>emptyList()
                : Collections.unmodifiableList(openFiles);
        this.memoryMaps = memoryMaps == null ? Collections.<NProcessMemoryMap>emptyList()
                : Collections.unmodifiableList(memoryMaps);
        this.sockets = sockets == null ? Collections.<NProcessSocket>emptyList()
                : Collections.unmodifiableList(sockets);
        this.environment = environment == null ? Collections.<String, String>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<String, String>(environment));
    }

    public static NProcessDetails empty(String processId) {
        return new NProcessDetails(processId, false,
                Collections.<NProcessOpenFile>emptyList(),
                Collections.<NProcessMemoryMap>emptyList(),
                Collections.<NProcessSocket>emptyList(),
                Collections.<String, String>emptyMap());
    }

    public String processId() {
        return processId;
    }

    public boolean available() {
        return available;
    }

    public List<NProcessOpenFile> openFiles() {
        return openFiles;
    }

    public List<NProcessMemoryMap> memoryMaps() {
        return memoryMaps;
    }

    public List<NProcessSocket> sockets() {
        return sockets;
    }

    public Map<String, String> environment() {
        return environment;
    }
}
