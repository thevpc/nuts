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
package net.thevpc.nuts.runtime.standalone.descriptor.parser;

import net.thevpc.nuts.core.NConstants;
import net.thevpc.nuts.artifact.*;
import net.thevpc.nuts.cmdline.NArg;
import net.thevpc.nuts.cmdline.NCmdLine;
import net.thevpc.nuts.command.NFetchMode;
import net.thevpc.nuts.reflect.NScorable;
import net.thevpc.nuts.reflect.NScorableContext;
import net.thevpc.nuts.reflect.NScore;
import net.thevpc.nuts.text.NVisitResult;
import net.thevpc.nuts.runtime.standalone.DefaultNArtifactCallBuilder;
import net.thevpc.nuts.runtime.standalone.DefaultNDescriptorBuilder;
import net.thevpc.nuts.runtime.standalone.repository.impl.maven.util.MavenUtils;
import net.thevpc.nuts.util.*;

import java.util.*;

import net.thevpc.nuts.runtime.standalone.io.util.ZipUtils;
import net.thevpc.nuts.runtime.standalone.security.util.CoreDigestHelper;
import net.thevpc.nuts.spi.*;

/**
 * Created by vpc on 1/15/17.
 */
@NComponentScope(NScopeType.WORKSPACE)
public class JarDescriptorContentParserComponent implements NDescriptorContentParserComponent {

    public static final Set<String> POSSIBLE_EXT = new HashSet<>(Collections.singletonList("jar"));//, "war", "ear"

    public JarDescriptorContentParserComponent() {
    }

    @NScore
    public static int getScore(NScorableContext criteria) {
        NDescriptorContentParserContext cons = criteria.criteria(NDescriptorContentParserContext.class);
        if (cons != null) {
            String e = NStringUtils.strip(cons.fileExtension());
            switch (e) {
                case "jar":
                case "war":
                case "ear": {
                    return NScorable.DEFAULT_SCORE + 10;
                }
                case "zip": {
                    return NScorable.DEFAULT_SCORE + 5;
                }
            }
        }
        return NScorable.UNSUPPORTED_SCORE;
    }

    @Override
    public NDescriptor parse(final NDescriptorContentParserContext parserContext) {
        if (!POSSIBLE_EXT.contains(parserContext.fileExtension())) {
            return null;
        }
        final NId JAVA = NId.get("java").get();
        final NRef<NDescriptor> nutsjson = NRef.ofNull();
        final NRef<NDescriptor> metainf = NRef.ofNull();
        final NRef<NDescriptor> maven = NRef.ofNull();
//        final NutsRef<String> mainClass = new NutsRef<>();

        ZipUtils.visitZipStream(parserContext.fullStream(), (path, inputStream) -> {
            switch (path) {
                case "META-INF/MANIFEST.MF": {
                    try {
                        metainf.setNonNull(NDescriptorParser.of()
                                .descriptorStyle(NDescriptorStyle.MANIFEST)
                                .parse(inputStream).orNull());
                    } finally {
                        inputStream.close();
                    }
                    break;
                }
                case ("META-INF/" + NConstants.Files.DESCRIPTOR_FILE_NAME):
                case ("META-INF/" + NConstants.Files.LEGACY_DESCRIPTOR_FILE_NAME): {
                    try {
                        nutsjson.setNonNull(NDescriptorParser.of()
                                .descriptorStyle(NDescriptorStyle.NUTS)
                                .parse(inputStream).get());
                    } finally {
                        inputStream.close();
                    }
                    break;
                }
                default: {
                    if (path.startsWith("META-INF/maven/") && path.endsWith("/pom.xml")) {
                        try {
                            maven.setNonNull(MavenUtils.of().parsePomXmlAndResolveParents(inputStream, NFetchMode.REMOTE, path, null));
                        } finally {
                            inputStream.close();
                        }
                        break;
                    } else if (path.startsWith("META-INF/nuts/") && (path.endsWith("/" + NConstants.Files.DESCRIPTOR_FILE_NAME) || path.endsWith("/" + NConstants.Files.LEGACY_DESCRIPTOR_FILE_NAME))) {
                        try {
                            nutsjson.setNonNull(NDescriptorParser.of()
                                    .descriptorStyle(NDescriptorStyle.NUTS)
                                    .parse(inputStream).orNull());
                        } finally {
                            inputStream.close();
                        }
                    }
                    break;
                }
            }
            //continue
            if(!nutsjson.isSet() || (!metainf.isSet() && !maven.isSet())){
                return NVisitResult.CONTINUE;
            }
            return NVisitResult.TERMINATE;
        });

        if (nutsjson.isSet()) {
            return nutsjson.get();
        }
        String mainClassString = null;
        if (metainf.isSet()) {
            if (metainf.get().executor() != null) {
                List<String> args = metainf.get().executor().arguments();
                for (int i = 0; i < args.size(); i++) {
                    String arg = args.get(i);
                    if (arg.startsWith("--main-class=")) {
                        mainClassString = NStringUtils.stripToNull(arg.substring("--main-class=".length()));
                        break;
                    } else if (arg.equals("--main-class")) {
                        i++;
                        if (i < args.size()) {
                            mainClassString = NStringUtils.stripToNull(args.get(i));
                        }
                    }
                }
            }
        }
        NDescriptor baseNutsDescriptor = null;
        if (maven.isSet()) {
            baseNutsDescriptor = maven.get();
            if (!NBlankable.isBlank(mainClassString)) {
                return baseNutsDescriptor.builder().executor(
                        new DefaultNArtifactCallBuilder()
                                .id(JAVA)
                                .arguments("--main-class=", mainClassString)
                                .build()
                ).build();
            }
        } else if (metainf.isSet()) {
            baseNutsDescriptor = metainf.get();
        }
        if (baseNutsDescriptor == null) {
            CoreDigestHelper d = new CoreDigestHelper();
            d.append(parserContext.fullStream());
            String artifactId = d.getDigest();
            baseNutsDescriptor = new DefaultNDescriptorBuilder()
                    .id(NIdBuilder.of("temp",artifactId).version("1.0").build())
                    .addFlag(mainClassString != null ? NDescriptorFlag.EXEC : null)
                    .packaging("jar")
                    .build();
        }
        boolean alwaysSelectAllMainClasses = false;
        NCmdLine cmd = NCmdLine.of(parserContext.parseOptions());
        NArg a;
        while (!cmd.isEmpty()) {
            if ((a = cmd.nextFlag("--all-mains").orNull()) != null) {
                alwaysSelectAllMainClasses = a.getBooleanValue().get();
            } else {
                cmd.skip();
            }
        }
//        if (NutsBlankable.isBlank(mainClassString) || alwaysSelectAllMainClasses) {
//            NExecutionEntry[] classes = NutsExecutionEntries.of()
//                    .parse(parserContext.getFullStream(), "jar", parserContext.getFullStream().toString());
//            if (classes.length == 0) {
//                return baseNutsDescriptor;
//            } else {
//                return baseNutsDescriptor.builder().setExecutor(new DefaultNArtifactCall(JAVA, new String[]{
//                        "--main-class=" + String.join(":",
//                                Arrays.stream(classes)
//                                        .map(x -> x.getName())
//                                        .collect(Collectors.toList())
//                        )}, null)).addFlag(NutsDescriptorFlag.EXEC).build();
//            }
//        } else {
        return baseNutsDescriptor;
//        }
    }

}
