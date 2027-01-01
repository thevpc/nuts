package net.thevpc.nuts.core.test;

import net.thevpc.nuts.runtime.standalone.xtra.ps.ProcessCgroup;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Tests for cgroup/service/container parsing in Nuts NPs. */
public class ProcessCgroupTest {
    @Test
    void parsesSystemdAndContainerCgroups() {
        ProcessCgroup ssh = ProcessCgroup.parse("12:memory:/system.slice/ssh.service\n");
        assertEquals("ssh.service", ssh.systemdUnit());
        assertEquals("ssh.service", ssh.serviceGroup());

        ProcessCgroup app = ProcessCgroup.parse(
                "0::/user.slice/user-1000.slice/user@1000.service/app.slice/app-org.gnome.Terminal-1234.scope");
        assertEquals("app-org.gnome.Terminal-1234.scope", app.systemdUnit());
        assertEquals("org.gnome.Terminal-1234", app.serviceGroup());

        ProcessCgroup docker = ProcessCgroup.parse(
                "0::/system.slice/docker-0123456789abcdef0123456789abcdef.scope");
        assertEquals("docker", docker.containerRuntime());
        assertEquals("0123456789ab", docker.containerId());
        assertEquals("docker:0123456789ab", docker.serviceGroup());

        ProcessCgroup podman = ProcessCgroup.parse("0::/user.slice/libpod-abcdef1234567890.scope");
        assertEquals("podman", podman.containerRuntime());
        assertEquals("abcdef123456", podman.containerId());

        ProcessCgroup kubepods = ProcessCgroup.parse("0::/kubepods/besteffort/pod1/docker/fedcba9876543210");
        assertEquals("docker", kubepods.containerRuntime());
        assertEquals("fedcba987654", kubepods.containerId());

        assertEquals("", ProcessCgroup.parse("0::/\n").serviceGroup());
        assertEquals("", ProcessCgroup.parse("").systemdUnit());
    }
}
