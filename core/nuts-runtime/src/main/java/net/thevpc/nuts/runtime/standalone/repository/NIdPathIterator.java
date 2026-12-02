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
package net.thevpc.nuts.runtime.standalone.repository;

import net.thevpc.nuts.artifact.NDefinitionFilter;
import net.thevpc.nuts.artifact.NId;
import net.thevpc.nuts.core.NSession;
import net.thevpc.nuts.elem.*;
import net.thevpc.nuts.io.NIOException;
import net.thevpc.nuts.io.NPath;
import net.thevpc.nuts.log.NLog;
import net.thevpc.nuts.core.NRepository;
import net.thevpc.nuts.runtime.standalone.util.NCoreLogUtils;
import net.thevpc.nuts.util.NBlankable;
import net.thevpc.nuts.util.NFilterOp;
import net.thevpc.nuts.util.NIllegalArgumentException;
import net.thevpc.nuts.pipeline.NIteratorBase;

import net.thevpc.nuts.text.NMsg;
import net.thevpc.nuts.util.NUnsupportedOperationException;

import java.util.LinkedList;
import java.util.Stack;

/**
 * Created by vpc on 2/21/17.
 */
public class NIdPathIterator extends NIteratorBase<NId> {

    private final NRepository repository;
    private final StackOrQueue<PathAndDepth> stack;
    private final NDefinitionFilter filter;
    private final NIdPathIteratorModel model;
    private final int maxDepth;
    private final NPath basePath;
    private final NPath rootFolder;
    private NId last;
    private long visitedFoldersCount;
    private long visitedFilesCount;
    private final NObjectElement extraProperties;
    private final String kind;

    public NIdPathIterator(NRepository repository, NPath rootFolder, NPath basePath, NDefinitionFilter filter, NIdPathIteratorModel model, int maxDepth, String kind, NObjectElement extraProperties, boolean bfs) {
        this.stack = bfs ? new OneQueue<>() : new OneStack<>();
        this.repository = repository;
        this.extraProperties = extraProperties;
        this.kind = kind;
        this.filter = filter;
        this.model = model;
        this.maxDepth = maxDepth;
        if (rootFolder == null) {
            throw new NIllegalArgumentException(NMsg.ofP("could not iterate over null rootFolder"));
        }
        this.basePath = basePath;
        this.rootFolder = rootFolder;
        NPath startUrl = rootFolder;
        if (basePath != null) {
            if (basePath.isAbsolute()) {
                throw new NIllegalArgumentException(NMsg.ofC("expected relative path : %s", basePath));
            } else {
                startUrl = startUrl.resolve(basePath);
            }
        }
        stack.add(new PathAndDepth(startUrl, true, 0));
    }

    @Override
    public NElement describe() {
        return NElement.ofObjectBuilder()
                .name("ScanPath")
                .set("repository", repository == null ? null : repository.name())
                .set("filter", NDescribables.describeResolveOrSimplify(filter))
                .add(basePath == null ? null : NElement.ofPair("path", NElement.of(basePath)))
                .set("root", NElement.of(rootFolder))
                .add((maxDepth < 0 || maxDepth == Integer.MAX_VALUE) ? null : NElement.ofPair("maxDepth", maxDepth))
                .addAll(extraProperties==null?null:extraProperties.children())
                .build();
    }

    @Override
    public boolean hasNextImpl() {
        last = null;
        while (!stack.isEmpty()) {
            PathAndDepth file = stack.remove();
            NSession session = repository.workspace().currentSession();
            if (file.folder) {
                String filterText = progressFilterText();
                if (filterText == null) {
                    session.terminal().printProgress(NMsg.ofC("%-14s %-8s %-8s in %s", repository.name(), kind, "search folder", NCoreLogUtils.forProgress(file.path)));
                } else {
                    session.terminal().printProgress(NMsg.ofC("%-14s %-8s %-8s (for %s) in %s", repository.name(), kind, "search folder", filterText, NCoreLogUtils.forProgress(file.path)));
                }
                visitedFoldersCount++;
                NPath[] children = new NPath[0];
                try {
                    children = file.path.stream().toArray(NPath[]::new);
                } catch (NIOException ex) {
                    //just log without stack trace!
                    printFailedFolder(session, file, filterText);
                    NLog.of(NIdPathIterator.class)//.error(ex)
                            .log(NMsg.ofJ("error listing : {0} : {1} : {2}", file.path, toString(), ex.toString()).asFine());
                } catch (Exception ex) {
                    printFailedFolder(session, file, filterText);
                    NLog.of(NIdPathIterator.class)
                            .log(NMsg.ofJ("error listing : {0} : {1}", file.path, toString()).asFineFail(ex));
                }
                boolean deep = file.depth < maxDepth;
                for (NPath child : children) {
                    if (child.isDirectory()) {
                        if (deep) {
                            stack.add(new PathAndDepth(child, true, file.depth + 1));
                        }
                    } else {
                        if (model.isDescFile(child)) {
                            stack.add(new PathAndDepth(child, false, file.depth));
                        }
                    }
                }
            } else {
                visitedFilesCount++;

                NId t = null;
                try {
                    t = model.parseId(file.path, rootFolder, filter, repository);
                } catch (Exception ex) {
                    NLog.of(NIdPathIterator.class)
                            .log(NMsg.ofJ("error parsing : {0} : {1}", file.path, toString()).asFineFail(ex));
                }
                if (t != null) {
                    last = t;
                    //break;
                    return true;
                }
            }
        }
        return last != null;
    }

    @Override
    public NId next() {
        NId ret = last;
        last = null;
        return ret;
    }

    @Override
    public void remove() {
        if (last != null) {
            model.undeploy(last);
        }
        throw new NUnsupportedOperationException(NMsg.ofP("unsupported Remove"));
    }

    public long getVisitedFoldersCount() {
        return visitedFoldersCount;
    }

    public long getVisitedFilesCount() {
        return visitedFilesCount;
    }

    private String progressFilterText() {
        if (filter == null) {
            return null;
        }
        NFilterOp op = filter.filterOp();
        if (op == NFilterOp.TRUE || op == NFilterOp.FALSE) {
            // "search folder (for true)" is noise: a TRUE filter means no filtering.
            return null;
        }
        String text = filter.toString();
        return NBlankable.isBlank(text) ? null : text;
    }

    private void printFailedFolder(NSession session, PathAndDepth file, String filterText) {
        if (filterText == null) {
            session.terminal().printProgress(NMsg.ofC("%-14s %-8s %-8s %s failed!", repository.name(), kind, "search folder", NCoreLogUtils.forProgress(file.path)));
        } else {
            session.terminal().printProgress(NMsg.ofC("%-14s %-8s %-8s %s (for %s) failed!", repository.name(), kind, "search folder", NCoreLogUtils.forProgress(file.path), filterText));
        }
    }

    private static class PathAndDepth {

        private final NPath path;
        private final int depth;
        private final boolean folder;

        public PathAndDepth(NPath path, boolean folder, int depth) {
            this.path = path;
            this.folder = folder;
            this.depth = depth;
        }
    }

    private static class OneStack<T> implements StackOrQueue<T> {
        private Stack<T> all = new Stack<T>();

        @Override
        public void add(T t) {
            all.push(t);
        }

        @Override
        public T remove() {
            return all.pop();
        }

        @Override
        public boolean isEmpty() {
            return all.isEmpty();
        }
    }

    private static class OneQueue<T> implements StackOrQueue<T> {
        private LinkedList<T> all = new LinkedList<>();

        @Override
        public void add(T t) {
            all.add(t);
        }

        @Override
        public T remove() {
            return all.removeFirst();
        }

        @Override
        public boolean isEmpty() {
            return all.isEmpty();
        }
    }

    private interface StackOrQueue<T> {
        void add(T t);

        T remove();

        boolean isEmpty();
    }
}
