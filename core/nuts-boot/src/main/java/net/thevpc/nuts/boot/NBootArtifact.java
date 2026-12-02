package net.thevpc.nuts.boot;

import java.net.URL;

/** An artifact resolved while loading the runtime. */
public final class NBootArtifact {
    private final String id;
    private final URL url;
    private final boolean includedInClasspath;

    public NBootArtifact(String id, URL url, boolean includedInClasspath) {
        this.id = id;
        this.url = url;
        this.includedInClasspath = includedInClasspath;
    }

    public String id() {
        return id;
    }

    public URL url() {
        return url;
    }

    public boolean isIncludedInClasspath() {
        return includedInClasspath;
    }
}
