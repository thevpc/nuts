package net.thevpc.nuts.runtime.standalone.repository;


import net.thevpc.nuts.core.NRepositorySpec;
import net.thevpc.nuts.runtime.standalone.workspace.NWorkspaceExt;
import net.thevpc.nuts.util.*;
import net.thevpc.nuts.runtime.standalone.util.NMapWithAlias;
import net.thevpc.nuts.text.NMsg;

import java.util.*;

public class DefaultNRepositoryDB  {
    /**
     * Immutable once published: readers never see a half-filled index. (The previous version flipped its
     * "valid" flag to true BEFORE clearing and refilling the two shared maps, so a second thread arriving
     * in that window read a cleared or half-built database and answered "repository not found".)
     */
    private static final class Snapshot {
        final NMapWithAlias<String, NRepositorySpec> byName = new NMapWithAlias<>();
        final NMapWithAlias<String, NRepositorySpec> byLocation = new NMapWithAlias<>();
    }

    /**
     * null = invalid, to be rebuilt by the next reader
     */
    private volatile Snapshot snapshot;
    public DefaultNRepositoryDB() {

    }

    public void invalidate(){
        // synchronized with the build: an invalidation can not be lost by publishing a snapshot that was
        // being built from the state it just made obsolete
        synchronized (this) {
            snapshot = null;
        }
    }

    public void validate(){
        snapshot();
    }

    private Snapshot snapshot() {
        Snapshot s = snapshot;
        if (s != null) {
            return s;
        }
        synchronized (this) {
            s = snapshot;
            if (s == null) {
                s = build();
                snapshot = s;
            }
            return s;
        }
    }

    private static Snapshot build() {
        Snapshot s = new Snapshot();
        for (NRepositorySpec templateRepositoryDefinition : NWorkspaceExt.of().getConfigModel().getTemplateRepositoryDefinitions()) {
            reg(s, templateRepositoryDefinition);
        }
        return s;
    }

    public Set<String> findAllNamesByName(String name) {
        return snapshot().byName.keySetWithAlias(name);
    }

    public NOptional<NRepositorySpec> getDefinitionByName(String name) {
        return NOptional.of(snapshot().byName.get(name), () -> NMsg.ofC("repository %s", name)).map(NRepositorySpec::copy);
    }

    public NOptional<NRepositorySpec> getDefinitionByPath(String name) {
        return NOptional.of(snapshot().byLocation.get(name), () -> NMsg.ofC("repository %s", name)).map(NRepositorySpec::copy);
    }

    private static void reg(Snapshot s, NRepositorySpec options) {
        options.create(true);
        String name = options.name();
        String location = options.sourceLocation().toString();
        s.byName.put(name, options);
        String[] aliases = options.aliases();
        if (aliases != null) {
            for (String alias : aliases) {
                alias=NStringUtils.stripToNull(alias);
                if (alias != null) {
                    s.byName.alias(alias, name);
                }
            }
        }
        s.byLocation.put(location, options);
    }


}
