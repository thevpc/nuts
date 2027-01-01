package net.thevpc.nuts.ext.sysinfo;

import net.thevpc.nuts.ext.sysinfo.model.StorageHealth;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LinuxStorageHealthProbeTest {
    @Test
    void readsSysfsBlockIdentityAndParsesSmartctlJson(@TempDir Path root) throws Exception {
        Path sys = root.resolve("sys");
        Path dev = root.resolve("dev");
        Files.createDirectories(dev);
        Path disk = sys.resolve("block/sda");
        Files.createDirectories(disk.resolve("device"));
        Files.createDirectories(disk.resolve("queue"));
        Files.write(disk.resolve("size"), "1953525168\n".getBytes(StandardCharsets.UTF_8));
        Files.write(disk.resolve("queue/rotational"), "0\n".getBytes(StandardCharsets.UTF_8));
        Files.write(disk.resolve("removable"), "0\n".getBytes(StandardCharsets.UTF_8));
        Files.write(disk.resolve("device/model"), "Test SSD 1TB\n".getBytes(StandardCharsets.UTF_8));
        Files.write(disk.resolve("device/vendor"), "ACME\n".getBytes(StandardCharsets.UTF_8));
        Files.write(disk.resolve("device/serial"), "SN12345\n".getBytes(StandardCharsets.UTF_8));
        Path loop = sys.resolve("block/loop0");
        Files.createDirectories(loop);
        Files.write(loop.resolve("size"), "100\n".getBytes(StandardCharsets.UTF_8));

        List<StorageHealth> list = new LinuxStorageHealthProbe(sys, dev, false).sample();
        assertEquals(1, list.size());
        StorageHealth h = list.get(0);
        assertEquals("sda", h.name());
        assertEquals("Test SSD 1TB", h.model());
        assertEquals("ACME", h.vendor());
        assertEquals("SN12345", h.serial());
        assertEquals(1953525168L * 512L, h.sizeBytes());
        assertFalse(h.rotational());
        assertFalse(h.removable());
        assertFalse(h.smartAvailable());

        String json = "{\"model_name\":\"Smart Model\",\"serial_number\":\"SN999\","
                + "\"smart_status\":{\"passed\":true},\"temperature\":{\"current\":41},"
                + "\"power_on_time\":{\"hours\":1234},"
                + "\"ata_smart_attributes\":{\"table\":[{\"id\":5,\"raw\":{\"value\":3}}]}}";
        StorageHealth parsed = LinuxStorageHealthProbe.parseSmartctlJson(h, json);
        assertNotNull(parsed);
        assertTrue(parsed.smartAvailable());
        assertTrue(parsed.smartPassed());
        assertEquals("Smart Model", parsed.model());
        assertEquals("SN999", parsed.serial());
        assertEquals(41.0, parsed.temperatureCelsius(), 0.001);
        assertEquals(1234, parsed.powerOnHours());
        assertEquals(3, parsed.reallocatedSectors());

        String nvmeJson = "{\"smart_status\":{\"passed\":false},"
                + "\"nvme_smart_health_information_log\":{\"temperature\":38,\"power_on_hours\":55,"
                + "\"media_errors\":7}}";
        StorageHealth nvme = LinuxStorageHealthProbe.parseSmartctlJson(h, nvmeJson);
        assertNotNull(nvme);
        assertTrue(nvme.smartAvailable());
        assertFalse(nvme.smartPassed());
        assertEquals(38.0, nvme.temperatureCelsius(), 0.001);
        assertEquals(55, nvme.powerOnHours());
        assertEquals(7, nvme.reallocatedSectors());
    }
}
