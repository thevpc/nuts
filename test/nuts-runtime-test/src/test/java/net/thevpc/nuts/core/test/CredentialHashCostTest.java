package net.thevpc.nuts.core.test;

import net.thevpc.nuts.runtime.standalone.io.util.CoreSecurityUtilsV2;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/**
 * The seeded public credentials use the minimum bcrypt cost, everything else keeps the full one,
 * and both kinds verify the same way.
 */
public class CredentialHashCostTest {

    private static String hash(String secret) {
        return new String(CoreSecurityUtilsV2.INSTANCE.defaultHashChars(secret.toCharArray()));
    }

    @Test
    public void publicDefaultsAreCheapAndStillVerify() {
        for (String s : new String[]{"admin", "user", ""}) {
            long t0 = System.nanoTime();
            char[] h = CoreSecurityUtilsV2.INSTANCE.defaultHashChars(s.toCharArray());
            long ms = (System.nanoTime() - t0) / 1_000_000;
            Assertions.assertTrue(new String(h).startsWith("$2a$04$"), "cost of '" + s + "': " + new String(h).substring(0, 7));
            Assertions.assertTrue(ms < 100, "default credential hash took " + ms + " ms");
            Assertions.assertTrue(CoreSecurityUtilsV2.INSTANCE.verifyOneWay(s.toCharArray(), h));
            Assertions.assertFalse(CoreSecurityUtilsV2.INSTANCE.verifyOneWay((s + "x").toCharArray(), h));
        }
    }

    @Test
    public void everyOtherSecretKeepsTheFullCost() {
        for (String s : new String[]{"Admin", "admin1", "correct horse battery staple", "p@ss"}) {
            char[] h = CoreSecurityUtilsV2.INSTANCE.defaultHashChars(s.toCharArray());
            Assertions.assertTrue(new String(h).startsWith("$2a$10$"), "cost of '" + s + "'");
            Assertions.assertTrue(CoreSecurityUtilsV2.INSTANCE.verifyOneWay(s.toCharArray(), h));
            Assertions.assertFalse(CoreSecurityUtilsV2.INSTANCE.verifyOneWay("wrong".toCharArray(), h));
        }
    }

    @Test
    public void hashesAreSalted() {
        Assertions.assertNotEquals(hash("admin"), hash("admin"));
        Assertions.assertNotEquals(hash("another secret"), hash("another secret"));
    }
}
