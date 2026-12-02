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
package net.thevpc.nuts.runtime.standalone.extension;

import net.thevpc.nuts.artifact.NId;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.net.URL;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Tracks the composite currently asking a leaf to load a class or resource. A leaf is
 * shared by the registry and therefore cannot keep a workspace composite as
 * its parent, but it still needs to resolve classes and resources from sibling leaves while
 * it is being used by one.
 */
final class NClassLoaderContext {
    private NClassLoaderContext() {
    }

    private static final ThreadLocal<Deque<NClassLoaderPeer>> ACTIVE =
            ThreadLocal.withInitial(ArrayDeque::new);
    private static final ThreadLocal<Boolean> SIBLING_LOOKUP =
            ThreadLocal.withInitial(() -> false);

    /**
     * Last composite that delegated through a given leaf on this thread.
     * <p>
     * A leaf is shared VM-wide and cannot keep a workspace composite as its
     * parent. Most sibling lookups happen while the composite is still on the
     * stack ({@link #ACTIVE}), but class linking may be deferred by the JVM
     * until after the original {@code loadClass} call has returned. Keeping the
     * last delegating composite around lets such deferred lookups keep using
     * the composite (and therefore its exact dependency versions) instead of
     * falling back to the VM-wide registry.
     */
    private static final ThreadLocal<Map<DefaultNLeafClassLoader, WeakReference<NClassLoaderPeer>>> LAST_PEER =
            ThreadLocal.withInitial(WeakHashMap::new);

    /**
     * Snapshot of the active classloader context across threads.
     */
    public static final class Snapshot implements AutoCloseable {
        private final List<NClassLoaderPeer> peers;
        private final boolean siblingLookup;

        Snapshot(List<NClassLoaderPeer> peers, boolean siblingLookup) {
            this.peers = peers;
            this.siblingLookup = siblingLookup;
        }

        public void restore() {
            ACTIVE.set(new ArrayDeque<>(peers));
            SIBLING_LOOKUP.set(siblingLookup);
        }

        @Override
        public void close() {
            ACTIVE.remove();
            SIBLING_LOOKUP.remove();
        }
    }

    static Snapshot snapshot() {
        Deque<NClassLoaderPeer> stack = ACTIVE.get();
        return new Snapshot(new ArrayList<>(stack), SIBLING_LOOKUP.get());
    }

    static Snapshot restore(Snapshot snapshot) {
        Snapshot prev = snapshot();
        if (snapshot != null) {
            snapshot.restore();
        } else {
            ACTIVE.remove();
            SIBLING_LOOKUP.remove();
        }
        return prev;
    }

    static void enter(NClassLoaderPeer peer) {
        ACTIVE.get().push(peer);
    }

    static void exit(NClassLoaderPeer peer) {
        Deque<NClassLoaderPeer> stack = ACTIVE.get();
        if (!stack.isEmpty() && stack.peek() == peer) {
            stack.pop();
        } else {
            stack.removeFirstOccurrence(peer);
        }
        if (stack.isEmpty()) {
            ACTIVE.remove();
        }
    }

    static NClassLoaderPeer current() {
        Deque<NClassLoaderPeer> stack = ACTIVE.get();
        return stack.isEmpty() ? null : stack.peek();
    }

    /**
     * Remember the composite currently delegating through the given child
     * classloader so that deferred sibling lookups (class linking, lazy
     * resource access) can stay scoped to that composite.
     */
    static void remember(NClassLoaderPeer peer, ClassLoader child) {
        if (peer != null && child instanceof DefaultNLeafClassLoader) {
            LAST_PEER.get().put((DefaultNLeafClassLoader) child, new WeakReference<>(peer));
        }
    }

    static NClassLoaderPeer lastPeer(ClassLoader requester) {
        if (!(requester instanceof DefaultNLeafClassLoader)) {
            return null;
        }
        Map<DefaultNLeafClassLoader, WeakReference<NClassLoaderPeer>> map = LAST_PEER.get();
        WeakReference<NClassLoaderPeer> ref = map.get(requester);
        NClassLoaderPeer peer = ref == null ? null : ref.get();
        if (ref != null && peer == null) {
            map.remove(requester);
        }
        return peer;
    }

    /**
     * Returns the composite that should scope a lookup originating from
     * {@code requester}: the active one when available, otherwise the last
     * composite that delegated through this leaf on the current thread.
     */
    static NClassLoaderPeer peerFor(ClassLoader requester) {
        NClassLoaderPeer peer = current();
        return peer != null ? peer : lastPeer(requester);
    }

    static boolean isSiblingLookup() {
        return SIBLING_LOOKUP.get();
    }

    static void beginSiblingLookup() {
        SIBLING_LOOKUP.set(true);
    }

    static void endSiblingLookup() {
        SIBLING_LOOKUP.remove();
    }
}

interface NClassLoaderPeer {
    Class<?> loadClassFromChildren(ClassLoader requester, String name)
            throws ClassNotFoundException;

    List<URL> loadResourcesFromChildren(ClassLoader requester, String name)
            throws IOException;

    default boolean isShortNameVersionAllowed(NId candidateId) {
        return true;
    }
}
