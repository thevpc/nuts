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
    public void invalidBase64ProducesErrorTree() {
        NElement e = NElementReader.ofTson().read("b: ^[invalid!!]");
        Assertions.assertTrue(e.isErrorTree(), "invalid Base64 should produce an error tree");
        Assertions.assertFalse(e.treeDiagnostics().isEmpty(), "invalid Base64 should produce a diagnostic");
    }

    @Test
    public void validBase64StillWorks() {
        NElement e = NElementReader.ofTson().read("b: ^[SGVsbG8=]");
        Assertions.assertFalse(e.isErrorTree(), "valid Base64 should not produce an error tree");
        Assertions.assertTrue(e.treeDiagnostics().isEmpty(), "valid Base64 should not produce a diagnostic");}
}
