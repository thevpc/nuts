package net.thevpc.nuts.core.test;

import net.thevpc.nuts.artifact.NId;
import net.thevpc.nuts.command.NFetchStrategy;
import net.thevpc.nuts.command.NSearch;
import net.thevpc.nuts.core.test.utils.TestUtils;
import net.thevpc.nuts.io.NPath;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

@Tag("local-only")
public class NetbeansVersionSearchTest {

    @BeforeAll
    public static void init() {
        TestUtils.openNewMinTestWorkspace("---local-urls");
    }

    @Test
    public void explicitVersionIsNotUpgradedToLatest() {
        if (!NPath.ofUserHome().resolve(".nuts/local-urls").isDirectory()) {
            return;
        }
        List<NId> ids = NSearch.of("org.apache.netbeans:netbeans#31")
                .fetchStrategy(NFetchStrategy.ONLINE)
                .getResultIds()
                .toList();
        Assertions.assertFalse(ids.isEmpty());
        Assertions.assertTrue(ids.stream().allMatch(x -> "31".equals(x.version().value())),
                "explicit #31 search returned other versions: " + ids);
    }
}
