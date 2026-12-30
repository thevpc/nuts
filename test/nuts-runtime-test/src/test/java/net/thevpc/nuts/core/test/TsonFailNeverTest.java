package net.thevpc.nuts.core.test;

import net.thevpc.nuts.core.test.utils.TestUtils;
import net.thevpc.nuts.elem.NElement;
import net.thevpc.nuts.elem.NElementReader;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assertions;

public class TsonFailNeverTest {

    @BeforeAll
    static void init() {
        TestUtils.openNewMinTestWorkspace();
    }

    @Test
    public void invalidTemporalLiteralsProduceErrorTree() {
        assertInvalidTemporal("d: 2025-02-30");
        assertInvalidTemporal("t: 25:99:00");
        assertInvalidTemporal("dt: 2025-02-30T10:30:00");
        assertInvalidTemporal("i: 2025-02-30T10:30:00Z");
    }

    private void assertInvalidTemporal(String tson) {
        NElement e = NElementReader.ofTson().read(tson);
        Assertions.assertTrue(e.isErrorTree(),
                "invalid temporal '" + tson + "' should produce an error tree");
        Assertions.assertEquals(1, e.treeDiagnostics().size(),
                "invalid temporal '" + tson + "' should produce exactly one diagnostic");
    }

    @Test
    public void validTemporalLiteralsStillWork() {
        NElement e1 = NElementReader.ofTson().read("d: 2025-12-01");
        Assertions.assertFalse(e1.isErrorTree());
        Assertions.assertTrue(e1.treeDiagnostics().isEmpty());

        NElement e2 = NElementReader.ofTson().read("t: 10:30:00");
        Assertions.assertFalse(e2.isErrorTree());
        Assertions.assertTrue(e2.treeDiagnostics().isEmpty());

        NElement e3 = NElementReader.ofTson().read("dt: 2025-12-01T10:30:00");
        Assertions.assertFalse(e3.isErrorTree());
        Assertions.assertTrue(e3.treeDiagnostics().isEmpty());
    }
}
