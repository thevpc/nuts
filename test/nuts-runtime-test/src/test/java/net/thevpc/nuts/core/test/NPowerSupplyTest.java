package net.thevpc.nuts.core.test;

import net.thevpc.nuts.platform.NPowerSupply;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class NPowerSupplyTest {
    @Test
    void batteryHealthAndRemainingTimeAreComputed() {
        NPowerSupply b = new NPowerSupply("BAT0", "Battery", "Discharging", 80, false,
                50_000_000, 25_000_000, 60_000_000, 10_000_000, 12_000_000, 123, "Li-ion");
        assertTrue(b.battery());
        assertEquals(80, b.capacityPercent());
        assertEquals("Discharging", b.status());
        assertEquals(83.33, b.healthPercent(), 0.1);
        assertEquals(150, b.remainingMinutes());
        assertEquals(123, b.cycleCount());
        assertEquals("Li-ion", b.technology());

        NPowerSupply charging = new NPowerSupply("BAT0", "Battery", "Charging", 50, false,
                10_000_000, 9_000_000, 10_000_000, 6_000_000, 0, 0, "");
        assertEquals(10, charging.remainingMinutes());

        NPowerSupply ac = new NPowerSupply("AC", "Mains", "", -1, true, 0, 0, 0, 0, 0, -1, "");
        assertFalse(ac.battery());
        assertTrue(ac.online());
    }
}
