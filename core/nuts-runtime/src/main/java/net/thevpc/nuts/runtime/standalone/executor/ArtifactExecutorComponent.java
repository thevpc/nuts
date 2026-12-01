/**
 * ====================================================================
 *            Nuts : Network Updatable Things Service
 *                  (universal package manager)
 * <br>
 * is a new Open Source Package Manager to help install packages
 * and libraries for runtime execution. Nuts is the ultimate companion for
 * maven (and other build managers) as it helps installing all package
 * dependencies at runtime. Nuts is not tied to java and is a good choice
 * to share shell scripts and other 'things' . Its based on an extensible
 * architecture to help supporting a large range of sub managers / repositories.
 * <br>
 *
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
package net.thevpc.nuts.runtime.standalone.executor;

import net.thevpc.nuts.artifact.NDefinition;
import net.thevpc.nuts.artifact.NId;
import net.thevpc.nuts.command.NExec;
import net.thevpc.nuts.command.NExecutionContext;
import net.thevpc.nuts.spi.NExecutorComponent;
import net.thevpc.nuts.reflect.NScore;
import net.thevpc.nuts.reflect.NScorable;

import java.util.ArrayList;
import java.util.List;

/**
 * TODO : please check why is this UNSUPPORTED?
 */
@NScore(fixed = NScorable.UNSUPPORTED_SCORE)
public class ArtifactExecutorComponent implements NExecutorComponent {

    private final NId id;
    private final boolean installedOnly;

    public ArtifactExecutorComponent(NId id, boolean installedOnly) {
        this.id = id;
        this.installedOnly = installedOnly;
    }

    @Override
    public NId id() {
        return id;
    }

    public int exec(NExecutionContext executionContext) {
        return execHelper(executionContext,false);
    }

    public void dryExec(NExecutionContext executionContext) {
        execHelper(executionContext,true);
    }

    public int execHelper(NExecutionContext executionContext, boolean dry) {
        NDefinition nutMainFile = executionContext.definition();
        List<String> execArgs = executionContext.executorOptions();
        List<String> appArgs = executionContext.arguments();

        List<String> app = new ArrayList<>();
        app.add(id.toString() + (installedOnly ? "!" : ""));
        app.add(nutMainFile.content().map(Object::toString).get());
        app.addAll(appArgs);

//        File directory = NutsBlankable.isBlank(dir) ? null : new File(executionContext.getWorkspace().io().expandPath(dir));
        return NExec.of()
                .command(app)
                .env(executionContext.env())
                .directory(executionContext.directory())
                .failFast(true)
                .executionType(executionContext.executionType())
                .run().exitCode();
    }

}
