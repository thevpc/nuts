/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package net.thevpc.nuts.runtime.standalone.workspace.cmd.settings.updatestats;

import net.thevpc.nuts.core.NConstants;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;


import net.thevpc.nuts.command.NUpdateStats;
import net.thevpc.nuts.core.NSession;
import net.thevpc.nuts.core.NWorkspace;
import net.thevpc.nuts.io.NOut;
import net.thevpc.nuts.io.NPath;
import net.thevpc.nuts.core.NRepository;
import net.thevpc.nuts.runtime.standalone.repository.impl.NRepositoryFolderHelper;
import net.thevpc.nuts.runtime.standalone.repository.impl.maven.util.MavenRepositoryFolderHelper;
import net.thevpc.nuts.runtime.standalone.workspace.NWorkspaceUtils;
import net.thevpc.nuts.spi.NRepositorySPI;
import net.thevpc.nuts.util.NAssert;
import net.thevpc.nuts.reflect.NScore;
import net.thevpc.nuts.util.NIllegalArgumentException;
import net.thevpc.nuts.text.NMsg;
import net.thevpc.nuts.reflect.NScorable;

/**
 * @author thevpc
 */
@NScore(fixed = NScorable.DEFAULT_SCORE)
public class DefaultNUpdateStats extends AbstractNUpdateStats {

    public DefaultNUpdateStats() {
        super();
    }

    @Override
    public NUpdateStats run() {
        boolean processed = false;
        NSession session=NSession.of();
        for (String repository : getRepositories()) {
            processed = true;
            NRepository repo = NWorkspace.of().getRepository(repository).get();
            NRepositorySPI repoSPI = NWorkspaceUtils.of().toRepositorySPI(repo);
            repoSPI.updateStatistics()
                    //                    .setFetchMode(NutsFetchMode.LOCAL)
                    .run();
        }
        for (Path repositoryPath : getPaths()) {
            processed = true;
            NAssert.requireNamedNonBlank(repositoryPath, "location");
            if (!Files.isDirectory(repositoryPath)) {
                throw new NIllegalArgumentException(NMsg.ofC("expected folder at location %s",repositoryPath));
            }
            File[] mavenRepoRootFiles = repositoryPath.toFile().listFiles(x
                    -> x.getName().equals("index.html")
                    || x.getName().equals("plugin-management.html")
                    || x.getName().equals("distribution-management.html")
                    || x.getName().equals("dependency-info.html")
                    || x.getName().equals("dependency-convergence.html")
                    || x.getName().equals("dependencies.html")
                    || x.getName().equals("plugins.html")
                    || x.getName().equals("project-info.html")
                    || x.getName().equals("project-summary.html")
            );
            if (mavenRepoRootFiles != null && mavenRepoRootFiles.length > 3) {
                new MavenRepositoryFolderHelper(null, NPath.of(repositoryPath)).reindexFolder();
                if (session.isPlainTrace()) {
                    session.terminal().out().println(NMsg.ofC("[%s] updated maven index %s", NWorkspace.of().workspaceLocation(), repositoryPath));
                }
            } else {
                File[] nutsRepoRootFiles = repositoryPath.toFile().listFiles(x
                        -> net.thevpc.nuts.runtime.standalone.util.CoreNConfigFiles.isConfigFileName(x.getName(), NConstants.Files.REPOSITORY_CONFIG_FILE_NAME)
                );
                if (nutsRepoRootFiles != null && nutsRepoRootFiles.length > 0) {
                    new NRepositoryFolderHelper(null, NPath.of(repositoryPath), false,"stats",null).reindexFolder();
                } else {
                    throw new NIllegalArgumentException(NMsg.ofP("unsupported repository folder"));
                }
                if (session.isPlainTrace()) {
                    NOut.println(NMsg.ofC("[%s] updated stats %s", NWorkspace.of().workspaceLocation(), repositoryPath));
                }
            }
        }
        if (!processed) {
            if (session.isPlainTrace()) {
                NOut.println(NMsg.ofC("%s updating workspace stats", NWorkspace.of().workspaceLocation()));
            }
            for (NRepository repo : NWorkspace.of().repositories()) {
                if (session.isPlainTrace()) {
                    NOut.println(NMsg.ofC("%s updating stats %s", NWorkspace.of().workspaceLocation(), repo));
                }
                NWorkspaceUtils.of().toRepositorySPI(repo).updateStatistics()
                        //                        .setFetchMode(NutsFetchMode.LOCAL)
                        .run();
            }
        }
        return this;
    }

    @Override
    public void add(String repo) {
        NAssert.requireNamedNonBlank(repo, "repository or path");
        if (repo.equals(".") || repo.equals("..") || repo.contains("/") || repo.contains("\\")) {
            addPath(Paths.get(repo));
        } else {
            addRepo(repo);
        }
    }
}
