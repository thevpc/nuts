package net.thevpc.nuts.runtime.standalone.security;

import net.thevpc.nuts.reflect.NScorable;
import net.thevpc.nuts.reflect.NScorableContext;

/** Scores the OS keychain agent above the default agent when a native keychain backend exists. */
public final class OsKeychainAuthenticationAgentScorer implements NScorable {
    public OsKeychainAuthenticationAgentScorer() {
    }

    @Override
    public int getScore(NScorableContext context) {
        return OsKeychainAuthenticationAgent.isAvailable() ? 30 : NScorable.UNSUPPORTED_SCORE;
    }
}
