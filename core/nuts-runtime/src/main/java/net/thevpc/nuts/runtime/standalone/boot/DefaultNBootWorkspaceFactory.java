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
package net.thevpc.nuts.runtime.standalone.boot;

import net.thevpc.nuts.boot.NBootOptionsInfo;
import net.thevpc.nuts.boot.NBootWorkspaceFactory;
import net.thevpc.nuts.boot.internal.util.NBootRuntimeRecord;
import net.thevpc.nuts.boot.internal.util.NBootUtils;
import net.thevpc.nuts.core.NBootOptions;
import net.thevpc.nuts.core.NWorkspace;

import net.thevpc.nuts.runtime.standalone.DefaultNBootOptionsBuilder;
import net.thevpc.nuts.runtime.standalone.extension.NIdClassLoaderRegistry;
import net.thevpc.nuts.runtime.standalone.workspace.DefaultNWorkspace;
import net.thevpc.nuts.runtime.standalone.workspace.config.NWorkspaceConfigApi;
import net.thevpc.nuts.reflect.NScorable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Created by vpc on 1/5/17.
 */
public class DefaultNBootWorkspaceFactory implements NBootWorkspaceFactory {

    public DefaultNBootWorkspaceFactory() {
    }

    @Override
    public int getBootScore(NBootOptionsInfo options) {
        return NScorable.DEFAULT_SCORE;
    }

    @Override
    public NWorkspace createWorkspace(NBootOptionsInfo bOptions) {
        if (bOptions == null) {
            bOptions = new NBootOptionsInfo();
        }
        NBootOptions info2 = new DefaultNBootOptionsBuilder(NRuntimeWorkspaceMaintenance.prepare(bOptions)).build();
        String workspaceLocation = info2.workspace().orNull();
        if(workspaceLocation!=null && workspaceLocation.matches("[a-z-]+://.*")){
            String protocol=workspaceLocation.substring(0,workspaceLocation.indexOf("://"));
            switch (protocol){
                case "local":{
                    return null;
                }
            }
            return null;
        }
        NIdClassLoaderRegistry.LEAF_PARENT(info2.classWorldLoader().orNull());
        DefaultNWorkspace workspace = new DefaultNWorkspace(bOptions, info2);
        if (workspaceLocation != null && !bOptions.runtimeBootArtifacts().isEmpty()
                && !Boolean.TRUE.equals(bOptions.dry()) && DefaultNWorkspace.RUNTIME_ID_STRING.equals(bOptions.runtimeId())) {
            NBootOptionsInfo bootOptions = bOptions;
            workspace.runWith(() -> {
                if (!workspace.isReadOnly()) {
                    try {
                        NWorkspaceConfigApi config = workspace.getConfigModel().getStoreModelApi();
                        if (config.getRuntimeId() == null || bootOptions.runtimeId().equals(config.getRuntimeId().toString())) {
                            Path root = Paths.get(workspaceLocation).toAbsolutePath().normalize();
                            Path requestedRoot = Paths.get(bootOptions.workspace()).toAbsolutePath().normalize();
                            boolean alias = !requestedRoot.equals(root);
                            Path runtimeJar = NBootUtils.toFile(bootOptions.runtimeBootArtifacts().get(0).url())
                                    .toPath().toAbsolutePath().normalize();
                            NBootOptionsInfo published = bootOptions;
                            if (Boolean.TRUE.equals(bootOptions.reset()) || Boolean.TRUE.equals(bootOptions.resetHard())
                                    || (alias && runtimeJar.startsWith(requestedRoot) && !runtimeJar.startsWith(root))) {
                                Path generation = Files.createTempDirectory(root, ".nuts-runtime-");
                                published = bootOptions.copy().runtimeBootArtifacts(
                                        NBootRuntimeRecord.copyArtifacts(bootOptions.runtimeBootArtifacts(), generation));
                            }
                            NBootRuntimeRecord.save(root, published,
                                    config.getJavaCommand(), config.getJavaOptions());
                            if (alias) {
                                NBootRuntimeRecord.save(requestedRoot, published,
                                        config.getJavaCommand(), config.getJavaOptions());
                            }
                        }
                    } catch (IOException ex) {
                        Logger.getLogger(DefaultNBootWorkspaceFactory.class.getName())
                                .log(Level.FINE, "Unable to save the workspace runtime record", ex);
                    }
                }
            });
        }
        return workspace;
    }

    @Override
    public String toString() {
        return "NBootWorkspaceFactory";
    }
}
