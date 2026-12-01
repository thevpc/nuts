/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package net.thevpc.nuts.core.test;

import net.thevpc.nuts.artifact.*;
import net.thevpc.nuts.command.NFetchStrategy;
import net.thevpc.nuts.command.NSearch;
import net.thevpc.nuts.core.NConstants;
import net.thevpc.nuts.core.NWorkspace;
import net.thevpc.nuts.core.test.utils.TestUtils;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import net.thevpc.nuts.pipeline.NStream;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 *
 * @author thevpc
 */
public class FindTest {
    @BeforeAll
    public static void init() {
        TestUtils.openNewMinTestWorkspace();
    }

    @Test
    public void find1() throws Exception {
        List<NId> def = NSearch.of().addId("nuts").latest(true).failFast(false)
//                .repository("maven-local")
                .definitionFilter(NDefinitionFilter.ofDeployed(true).and(NDefinitionFilter.ofDefaultVersion(true)))
                .getResultIds().toList();

        TestUtils.println(def);
    }

    @Test()
    public void find2() {
        NStream<NId> result = NSearch.of()
                .latest(true).addId(NConstants.Ids.NUTS_API).getResultIds();
        //There is one result because nuts id is always installed
        Assertions.assertTrue(result.count()>0);
    }

    @Test()
    public void find3() {
        NStream<NId> result = NSearch.of()
                .latest(true).addId(NConstants.Ids.NUTS_API).getResultIds();
        Assertions.assertTrue(result.count() > 0);
    }

    @Test()
    public void find4() throws Exception {

        List<NId> result1 = NSearch.of().latest(true).addId("nuts-runtime").getResultIds().toList();
        List<NId> result2 = NSearch.of().latest(false).addId("nuts-runtime").getResultIds().toList();
        TestUtils.println(result1);
        TestUtils.println(result2);
        Assertions.assertTrue(result1.size() > 0);
    }

    @Test()
    public void find5() throws Exception {
        List<NId> result1 = NSearch.of().configure(false, "nuts-runtime").getResultIds().toList();
        List<NId> result2 = NSearch.of().configure(false, "--latest", "nuts-runtime").getResultIds().toList();
        TestUtils.println("=====================");
        TestUtils.println(result1);
        TestUtils.println("=====================");
        TestUtils.println(result2);
        TestUtils.println("=====================");
        Assertions.assertTrue(result1.size() > 0);
    }


    @Test
    public void find6(@TempDir Path repository) throws IOException {
        writePom(repository, "app", "<dependencies><dependency><groupId>test.inline</groupId>"
                + "<artifactId>dependency</artifactId><version>1.0</version><type>pom</type>"
                + "</dependency></dependencies>");
        writePom(repository, "dependency", "");
        NWorkspace workspace = NWorkspace.of();
        workspace.addRepository("inline-deps-test=maven@" + repository);
        try {
            List<NId> matches = NSearch.of("test.inline:app#1.0")
                    .fetchStrategy(NFetchStrategy.OFFLINE)
                    .dependencyFilter(NDependencyFilter.ofOptional(false))
                    .inlineDependencies(true).failFast(true)
                    .latest(true).getResultIds().toList();
            Assertions.assertTrue(matches.stream().anyMatch(id -> id.artifactId().equals("dependency")),
                    () -> "inlined dependency not found in " + matches);
        } finally {
            workspace.removeRepository("inline-deps-test");
        }
    }

    private static void writePom(Path repository, String artifact, String dependencies) throws IOException {
        Path version = Files.createDirectories(repository.resolve("test/inline").resolve(artifact).resolve("1.0"));
        String pom = "<project><modelVersion>4.0.0</modelVersion><groupId>test.inline</groupId>"
                + "<artifactId>" + artifact + "</artifactId><version>1.0</version><packaging>pom</packaging>"
                + dependencies + "</project>";
        Files.write(version.resolve(artifact + "-1.0.pom"), pom.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    public void find7() throws Exception {
        NStream<NId> resultIds = NSearch.of().addId("net.thevpc.scholar.doovos.kernel:doovos-kernel-core")
                .latest(true).inlineDependencies(true).getResultIds();
        TestUtils.println(resultIds.toList());
    }



}
