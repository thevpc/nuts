/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package net.thevpc.nuts.runtime.standalone.workspace.cmd.settings.backup;

import net.thevpc.nuts.cmdline.NArg;
import net.thevpc.nuts.cmdline.NCmdLine;
import net.thevpc.nuts.core.NConstants;
import net.thevpc.nuts.core.NSession;
import net.thevpc.nuts.core.NStoreKey;
import net.thevpc.nuts.core.NWorkspace;
import net.thevpc.nuts.elem.NElementReader;
import net.thevpc.nuts.elem.NObjectElement;


import net.thevpc.nuts.io.*;
import net.thevpc.nuts.platform.NStoreType;
import net.thevpc.nuts.runtime.standalone.util.CoreNUtils;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.settings.AbstractNSettingsSubCommand;
import net.thevpc.nuts.text.NMsg;
import net.thevpc.nuts.platform.NPlatformHome;
import net.thevpc.nuts.reflect.NScore;
import net.thevpc.nuts.reflect.NScorable;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/**
 * @author thevpc
 */
@NScore(fixed = NScorable.DEFAULT_SCORE)
public class NSettingsBackupSubCommand extends AbstractNSettingsSubCommand {
    public NSettingsBackupSubCommand() {
        super();
    }

    @Override
    public boolean exec(NCmdLine cmdLine, Boolean autoSave) {
        NSession session= NSession.of();
        if (cmdLine.next("backup").isPresent()) {
            cmdLine.commandName("settings backup");
            String file = null;
            NArg a;
            while (cmdLine.hasNext()) {
                if ((a = cmdLine.nextEntry("--file", "-f").orNull()) != null) {
                    file = a.literalValue().asString().orElse("");
                } else if (cmdLine.peek().get().isNonOption()) {
                    file = cmdLine.nextEntry().get().literalValue().asString().orElse("");
                } else {
                    session.configureLast(cmdLine);
                }
            }
            if (cmdLine.isExecMode()) {
                List<String> all = new ArrayList<>();
                all.add(net.thevpc.nuts.runtime.standalone.util.CoreNConfigFiles.readable(NWorkspace.of().workspaceLocation().toPath().get()
                        .resolve(NConstants.Files.WORKSPACE_CONFIG_FILE_NAME)).toString()
                );
                for (NStoreType storeType : NStoreType.values()) {
                    NPath r = NPath.of(NStoreKey.of(storeType));
                    if (r.isDirectory()) {
                        all.add(r.toString());
                    }
                }
                if (file == null || file.isEmpty()) {
                    file = session.workspace().name() + ".zip";
                } else if (file.endsWith("/") || file.endsWith("\\")) {
                    file += session.workspace().name() + ".zip";
                } else if (Files.isDirectory(Paths.get(file))) {
                    file += File.separator + session.workspace().name() + ".zip";
                }
                if (Paths.get(file).getFileName().toString().indexOf('.') < 0) {
                    file += ".zip";
                }
                NCompress cmp = NCompress.of();
                for (String s : all) {
                    cmp.source(NPath.of(s));
                }
                cmp.to(file).run();
            }
            return true;
        } else if (cmdLine.next("restore").isPresent()) {
            cmdLine.commandName("settings restore");
            String file = null;
            String ws = null;
            NArg a;
            while (cmdLine.hasNext()) {
                if ((a = cmdLine.nextEntry("--file", "-f").orNull()) != null) {
                    file = a.literalValue().asString().orElse("");
                } else if ((a = cmdLine.nextEntry("--workspace", "-w").orNull()) != null) {
                    ws = a.literalValue().asString().orElse("");
                } else if (cmdLine.peek().get().isNonOption()) {
                    file = cmdLine.nextEntry().get().literalValue().asString().orElse("");
                } else {
                    session.configureLast(cmdLine);
                }
            }
            if (file == null || file.isEmpty()) {
                file = session.workspace().name() + ".zip";
            } else if (file.endsWith("/") || file.endsWith("\\")) {
                file += session.workspace().name() + ".zip";
            } else if (Files.isDirectory(Paths.get(file))) {
                file += File.separator + session.workspace().name() + ".zip";
            }
            if (Paths.get(file).getFileName().toString().indexOf('.') < 0 && !Files.exists(Paths.get(file))) {
                file += ".zip";
            }
            if (!Files.isRegularFile(Paths.get(file))) {
                cmdLine.throwMissingArgument(NMsg.ofC("not a valid file : %s", file));
            }
            if (cmdLine.isExecMode()) {
                NObjectElement[] nutsWorkspaceConfigRef = new NObjectElement[1];
                NUncompress.of()
                        .from(NPath.of(file))
                        .visit(new NUncompressVisitor() {
                            @Override
                            public boolean visitFolder(String path) {
                                return true;
                            }

                            @Override
                            public boolean visitFile(String path, InputStream inputStream) {
                                if (path.startsWith("/") && net.thevpc.nuts.runtime.standalone.util.CoreNConfigFiles.isConfigFileName(path.substring(1), NConstants.Files.WORKSPACE_CONFIG_FILE_NAME)) {
                                    NObjectElement e = net.thevpc.nuts.runtime.standalone.util.CoreNConfigFiles.reader().read(inputStream, NObjectElement.class).asObject().get();
                                    nutsWorkspaceConfigRef[0] = e;
                                    return false;
                                }
                                return true;
                            }
                        }).run();
                if (nutsWorkspaceConfigRef[0] == null) {
                    cmdLine.throwMissingArgument(NMsg.ofC("not a valid file : %s", file));
                }
                if (ws == null || ws.isEmpty()) {
                    ws = nutsWorkspaceConfigRef[0].getStringValue("name").get();
                }
                if (ws == null || ws.isEmpty()) {
                    cmdLine.throwMissingArgument(NMsg.ofC("not a valid file : %s", file));
                }
                // names coming from a backup archive are untrusted: never let one
                // redirect the restore outside of the platform workspace home
                ws = CoreNUtils.resolveValidWorkspaceName(ws);
                String platformHomeFolder = NPlatformHome.of(null, NWorkspace.of().storedConfig().isSystem()).getWorkspaceLocation(ws);
                NUncompress.of()
                        .from(NPath.of(file))
                        .to(NPath.of(platformHomeFolder))
                        .skipRoot(true).run();
                if (session.isPlainTrace()) {
                    NOut.println(NMsg.ofC("restore %s to %s", file, platformHomeFolder));
                }
            }
            return true;
        }
        return false;
    }

}
