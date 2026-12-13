package net.thevpc.nuts.core.test;

import net.thevpc.nuts.artifact.NDescriptor;
import net.thevpc.nuts.artifact.NDescriptorBuilder;
import net.thevpc.nuts.artifact.NId;
import net.thevpc.nuts.core.NWorkspace;
import net.thevpc.nuts.core.test.utils.TestUtils;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Collections;

/**
 * A runtime artifact is already built: an unresolvable build-time parent POM
 * must not make the artifact itself unusable (this used to break
 * {@code nuts install} for applications published without their parent POM in
 * the same repository).
 */
public class MissingParentDescriptorTest {

    @BeforeAll
    static void init() {
        TestUtils.openNewMinTestWorkspace("--fetch=offline");
    }

    @Test
    public void missingParentFallsBackToTheRawDescriptor() {
        NDescriptor descriptor = NDescriptorBuilder.of()
                .id("test:missing-parent-child#1.0")
                .parents(Collections.singletonList(NId.get("com.test:does-not-exist-parent#9.9").get()))
                .build();

        NDescriptor effective = NWorkspace.of().resolveEffectiveDescriptor(descriptor);

        Assertions.assertNotNull(effective);
        Assertions.assertEquals(descriptor.id().longName(), effective.id().longName());
        Assertions.assertEquals(descriptor.dependencies(), effective.dependencies());
    }
}
