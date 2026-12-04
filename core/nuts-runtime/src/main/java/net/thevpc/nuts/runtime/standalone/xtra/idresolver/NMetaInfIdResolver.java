package net.thevpc.nuts.runtime.standalone.xtra.idresolver;

import net.thevpc.nuts.core.NConstants;
import net.thevpc.nuts.artifact.NDescriptor;
import net.thevpc.nuts.artifact.NDescriptorParser;
import net.thevpc.nuts.artifact.NId;
import net.thevpc.nuts.io.NPath;
import net.thevpc.nuts.log.NLog;
import net.thevpc.nuts.log.NMsgIntent;
import net.thevpc.nuts.reflect.NReflectUtils;
import net.thevpc.nuts.runtime.standalone.io.urlpart.URLPart;
import net.thevpc.nuts.runtime.standalone.repository.impl.maven.pom.api.NPomId;
import net.thevpc.nuts.runtime.standalone.repository.impl.maven.pom.NPomXmlParser;

import net.thevpc.nuts.util.NBlankable;
import net.thevpc.nuts.text.NMsg;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.util.*;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class NMetaInfIdResolver {

    //    private NutsWorkspace ws;

    public NMetaInfIdResolver() {
    }

    public NId[] resolvePomIds(NPath baseUrl) {
        return resolvePomIds(baseUrl, null);
    }

    public NId[] resolvePomIds(NPath baseUrl, String referenceResourcePath) {
        List<NId> all = new ArrayList<>();
        final URLPart aa = URLPart.of(baseUrl.toURL().get());
        String basePath = aa.getPath().substring(0, aa.getPath().length() - (referenceResourcePath == null ? 0 : referenceResourcePath.length()));
        if (!basePath.endsWith("/")) {
            basePath += "/";
        }
//        final URLPart p2 = aa.rootSibling(basePath + "META-INF/nuts/nuts.properties");
//        InputStream inputStream = p2.getInputStream(session);

        final URLPart p = aa.rootSibling(basePath + "META-INF/nuts");
        int beforeSize = all.size();
        URLPart[] children = p.getChildren(false, true, new NJsonURLFilter());
        for (URLPart url : children) {
            if (url != null) {
                try (InputStream is = url.getInputStream()) {
                    NDescriptor d = NDescriptorParser.of().parse(is).get();
                    NId id = d.id();
                    if (id != null && id.version() != null && !id.version().isBlank()) {
                        all.add(id);
                    }
                } catch (Exception ex) {
                    NLog.of(NPomXmlParser.class)
                            .log(NMsg.ofC("failed to parse pom file %s : %s", url, ex)
                                    .withIntent(NMsgIntent.ALERT)
                                    .withLevel(Level.FINEST));
                }
            }
        }

        children = p.getChildren(false, true, new NPropsURLFilter());
        for (URLPart url : children) {
            if (url != null) {
                try {

                    Properties prop = new Properties();
                    try (InputStream is = url.getInputStream()) {
                        prop.load(is);
                    } catch (IOException e) {
                        //
                    }
                    String version = prop.getProperty("id");
                    if (!NBlankable.isBlank(version)) {
                        NId id = NId.get(version).orNull();
                        if (id != null && id.version() != null && !id.version().isBlank()) {
                            all.add(id);
                        }
                    }
                } catch (Exception ex) {
                    NLog.of(NPomXmlParser.class)
                            .log(NMsg.ofC("failed to parse pom file %s : %s", url, ex)
                                    .asFineAlert()
                            );
                }
            }
        }

        if (beforeSize == all.size()) {
            //no found !
            if (basePath.endsWith("/target/classes/")) {
                String s2 = basePath.substring(0, basePath.length() - "/target/classes/".length()) + "/pom.xml";
                //this is most likely to be a maven project

            }
        }
        return all.toArray(new NId[0]);
    }

    /**
     * resolve all Maven/Nuts artifact definitions in the classloader that has
     * loaded <code>clazz</code>
     *
     * @param clazz class
     * @return artifacts array in the form groupId:artfcatId#version
     */
    public NId[] resolvePomIds(Class clazz) {
        List<NId> all = new ArrayList<>();
        try {
            final String n = clazz.getName().replace('.', '/').concat(".class");
            final Enumeration<URL> r = clazz.getClassLoader().getResources(n);
            for (URL url : Collections.list(r)) {
                all.addAll(Arrays.asList(resolvePomIds(
                        NPath.of(url), n)));
            }
        } catch (IOException ex) {
            NLog.of(NPomXmlParser.class)
                    .log(NMsg.ofC("failed to parse class %s : %s", clazz.getName(), ex)
                            .asFinestAlert()
                    );
        }
        if (all.isEmpty() && NReflectUtils.isProxyType(clazz)) {
            Class s = NReflectUtils.unproxyType(clazz);
            if (s != null) {
                return resolvePomIds(s);
            }
        }
        return all.toArray(new NId[0]);
    }


    public NPomId resolvePomId(Class clazz, String groupId, String artifactId, String defaultValue) {
        String ver = resolvePomVersion(clazz, groupId, artifactId, defaultValue);
        return new NPomId(
                groupId, artifactId, ver
        );
    }

    public String resolvePomVersion(String groupId, String artifactId, String defaultValue) {
        URL url = Thread.currentThread().getContextClassLoader().getResource("META-INF/maven/" + groupId + "/" + artifactId + "/pom.properties");

        if (url != null) {
            Properties p = new Properties();
            try {
                try (InputStream is = url.openStream()) {
                    p.load(is);
                }
            } catch (IOException e) {
                //
            }
            String version = p.getProperty("version");
            if (version != null && version.trim().length() != 0) {
                return version;
            }
        }
        return defaultValue;
    }

    public String resolvePomVersion(Class clazz, String groupId, String artifactId, String defaultValue) {
        URL url = clazz.getClassLoader().getResource("META-INF/maven/" + groupId + "/" + artifactId + "/pom.properties");

        if (url != null) {
            Properties p = new Properties();
            try {
                try (InputStream is = url.openStream()) {
                    p.load(is);
                }
            } catch (IOException e) {
                //
            }
            String version = p.getProperty("version");
            if (version != null && version.trim().length() != 0) {
                return version;
            }
        }
        return defaultValue;
    }

    public NPomId resolvePropertiesPomId(InputStream stream) {
        Properties prop = new Properties();
        try {
            prop.load(stream);
        } catch (IOException e) {
            //
        }
        String version = prop.getProperty("version");
        String groupId = prop.getProperty("groupId");
        String artifactId = prop.getProperty("artifactId");
        if (version != null && version.trim().length() != 0) {
            return new NPomId(groupId, artifactId, version);
        }
        return null;
    }

    public NPomId[] resolveJarPomIds(InputStream jarStream) throws IOException {
        final List<NPomId> list = new ArrayList<>();
        visitZipStream(jarStream, new InputStreamVisitor() {
            @Override
            public boolean visit(String path, InputStream inputStream) {
                if (path.startsWith("META-INF/")
                        && path.endsWith("/pom.properties")) {

                    NPomId id = resolvePropertiesPomId(inputStream);
                    if (id != null) {
                        list.add(new NPomId(
                                id.getGroupId(),
                                id.getArtifactId(),
                                id.getVersion()
                        ));
                    }
                }
                return true;
            }
        });
        return list.toArray(new NPomId[0]);
    }

    public NPomId resolveJarPomId(InputStream jarStream) throws IOException {
        NPomId[] v = resolveJarPomIds(jarStream);
        if (v.length == 0) {
            return null;
        }
        if (v.length >= 2) {
            throw new IllegalArgumentException("too many Ids");
        }
        return v[0];
    }

    private boolean visitZipStream(InputStream zipFile, InputStreamVisitor visitor) throws IOException {
        //byte[] buffer = new byte[4 * 1024];

        //get the zip file content
        ZipInputStream zis = null;
        try {
            zis = new ZipInputStream(zipFile);
            //get the zipped file list entry
            ZipEntry ze = zis.getNextEntry();
            final ZipInputStream finalZis = zis;
            InputStream entryInputStream = new InputStream() {
                @Override
                public int read() throws IOException {
                    return finalZis.read();
                }

                @Override
                public int read(byte[] b) throws IOException {
                    return finalZis.read(b);
                }

                @Override
                public int read(byte[] b, int off, int len) throws IOException {
                    return finalZis.read(b, off, len);
                }

                @Override
                public void close() throws IOException {
                    finalZis.closeEntry();
                }
            };

            while (ze != null) {

                String fileName = ze.getName();
                if (!fileName.endsWith("/")) {
                    if (!visitor.visit(fileName, entryInputStream)) {
                        break;
                    }
                }
                ze = zis.getNextEntry();
            }
        } finally {
            if (zis != null) {
                zis.close();
            }
        }

        return false;
    }

    private interface InputStreamVisitor {

        boolean visit(String path, InputStream inputStream) throws IOException;
    }

    private static class NJsonURLFilter implements Predicate<URLPart> {

        public NJsonURLFilter() {
        }

        @Override
        public boolean test(URLPart path) {
            return path.getName().equals(NConstants.Files.DESCRIPTOR_FILE_NAME) || path.getName().equals(NConstants.Files.LEGACY_DESCRIPTOR_FILE_NAME);
        }
    }

    private static class NPropsURLFilter implements Predicate<URLPart> {

        public NPropsURLFilter() {
        }

        @Override
        public boolean test(URLPart path) {
            return path.getName().equals("nuts.properties");
        }
    }

}
