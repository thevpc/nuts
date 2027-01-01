package net.thevpc.nuts.ext.sysinfo;

import net.thevpc.nuts.ext.sysinfo.model.HardwareSensor;
import net.thevpc.nuts.ext.sysinfo.model.PressureStats;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LinuxSensorProbeTest {
    @Test
    void readsHwmonAndThermalSensors(@TempDir Path root) throws Exception {
        Path hw = root.resolve("sys/class/hwmon/hwmon0");
        Files.createDirectories(hw);
        Files.writeString(hw.resolve("name"), "coretemp\n");
        Files.writeString(hw.resolve("temp1_input"), "45000\n");
        Files.writeString(hw.resolve("temp1_max"), "100000\n");
        Files.writeString(hw.resolve("temp1_crit"), "95000\n");
        Files.writeString(hw.resolve("temp1_label"), "Package id 0\n");
        Files.writeString(hw.resolve("fan1_input"), "1200\n");
        Files.writeString(hw.resolve("in0_input"), "12000\n");
        Files.writeString(hw.resolve("in0_min"), "0\n");
        Files.writeString(hw.resolve("in0_max"), "15000\n");
        Files.writeString(hw.resolve("power1_average"), "25000000\n");
        Files.writeString(hw.resolve("curr1_input"), "1500\n");
        Files.writeString(hw.resolve("freq1_input"), "2400000000\n");
        Files.writeString(hw.resolve("energy1_input"), "5000000\n");
        // A label without a matching input is ignored.
        Files.writeString(hw.resolve("temp2_label"), "unused\n");

        Path zone = root.resolve("sys/class/thermal/thermal_zone0");
        Files.createDirectories(zone);
        Files.writeString(zone.resolve("type"), "x86_pkg_temp\n");
        Files.writeString(zone.resolve("temp"), "41000\n");
        Files.writeString(zone.resolve("trip_point_0_temp"), "85000\n");
        Files.writeString(zone.resolve("trip_point_1_temp"), "95000\n");

        List<HardwareSensor> sensors = new LinuxHardwareSensorProbe(root.resolve("sys")).sample();
        assertEquals(8, sensors.size());
        HardwareSensor temp = find(sensors, "hwmon:hwmon0:temp1");
        assertEquals("coretemp", temp.chip());
        assertEquals("Package id 0", temp.label());
        assertEquals("temperature", temp.kind());
        assertEquals("°C", temp.unit());
        assertEquals(45.0, temp.value(), 0.0001);
        assertEquals(100.0, temp.max(), 0.0001);
        assertEquals(95.0, temp.critical(), 0.0001);
        assertEquals(1200.0, find(sensors, "hwmon:hwmon0:fan1").value(), 0.0001);
        assertEquals(12.0, find(sensors, "hwmon:hwmon0:in0").value(), 0.0001);
        assertEquals(15.0, find(sensors, "hwmon:hwmon0:in0").max(), 0.0001);
        assertEquals(25.0, find(sensors, "hwmon:hwmon0:power1").value(), 0.0001);
        assertEquals(1.5, find(sensors, "hwmon:hwmon0:curr1").value(), 0.0001);
        assertEquals(2400.0, find(sensors, "hwmon:hwmon0:freq1").value(), 0.0001);
        assertEquals(5.0, find(sensors, "hwmon:hwmon0:energy1").value(), 0.0001);
        HardwareSensor thermal = find(sensors, "thermal:thermal_zone0");
        assertEquals("x86_pkg_temp", thermal.label());
        assertEquals(41.0, thermal.value(), 0.0001);
        assertEquals(85.0, thermal.critical(), 0.0001);
    }

    @Test
    void readsPsiPressure(@TempDir Path root) throws Exception {
        Path pressure = root.resolve("proc/pressure");
        Files.createDirectories(pressure);
        Files.writeString(pressure.resolve("cpu"), "some avg10=1.25 avg60=0.50 avg300=0.10 total=123456\nfull avg10=0.00 avg60=0.00 avg300=0.00 total=0\n");
        Files.writeString(pressure.resolve("memory"), "some avg10=2.50 avg60=1.00 avg300=0.25 total=999\nfull avg10=0.10 avg60=0.05 avg300=0.01 total=100\n");
        Files.writeString(pressure.resolve("io"), "some avg10=0.75 avg60=0.25 avg300=0.05 total=555\nfull avg10=0.25 avg60=0.10 avg300=0.02 total=222\n");

        PressureStats p = new LinuxPressureProbe(root.resolve("proc")).sample();
        assertTrue(p.available());
        assertEquals(1.25, p.cpuSome().avg10(), 0.0001);
        assertEquals(123456, p.cpuSome().totalMicros());
        assertEquals(2.50, p.memorySome().avg10(), 0.0001);
        assertEquals(0.10, p.memoryFull().avg10(), 0.0001);
        assertEquals(0.75, p.ioSome().avg10(), 0.0001);
        assertEquals(0.25, p.ioFull().avg10(), 0.0001);
        assertFalse(PressureStats.empty().available());
        assertFalse(PressureStats.Line.empty().available());
    }

    private static HardwareSensor find(List<HardwareSensor> list, String id) {
        return list.stream().filter(s -> id.equals(s.id())).findFirst().orElseThrow();
    }
}
