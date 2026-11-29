package net.thevpc.nuts.runtime.standalone.workspace.cmd.recom;

import net.thevpc.nuts.core.NWorkspace;
import net.thevpc.nuts.util.NLiteral;
import net.thevpc.nuts.runtime.standalone.workspace.NWorkspaceExt;

import java.util.Map;
import java.util.concurrent.CompletableFuture;

public class SafeRecommendationConnector implements RecommendationConnector {
    private final RecommendationConnector c;

    public SafeRecommendationConnector(RecommendationConnector c) {
        this.c = c;
    }

    /**
     * {@code ---recommendations=false} switches the remote recommendation/tracking requests off. Before, only the
     * first-boot companion lookup honoured it: running an application always sent the artifact id and the
     * environment (os, arch, shell, java, locale, time zone, a per-user id) to the endpoint.
     */
    private static boolean isEnabled() {
        try {
            NLiteral v = NWorkspaceExt.of().getModel().bootModel.getCustomBootOptions().get("---recommendations");
            return v == null || v.asBoolean().orElse(true);
        } catch (RuntimeException ex) {
            return true;
        }
    }

    /**
     * Starts the recommendation request on its own daemon thread and returns immediately; the answer (null when
     * disabled or unavailable) is available through the returned future for a caller that wants it later. The
     * request itself is a GET of the endpoint redirector then a POST, up to 500 ms each: it must never delay what
     * the user asked for, which is why the execution path does not wait for it.
     */
    public CompletableFuture<Map> requestRecommendationsAsync(RequestQueryInfo ri, NRecommendationPhase phase, boolean failure) {
        final CompletableFuture<Map> result = new CompletableFuture<>();
        if (!isEnabled()) {
            result.complete(null);
            return result;
        }
        NWorkspace.of().runWith(() -> {
            Thread t = new Thread(() -> {
                try {
                    result.complete(NWorkspaceExt.of().getModel().recomm.getRecommendations(ri, phase, failure));
                } catch (Throwable ex3) {
                    result.complete(null); //just ignore
                }
            }, "nuts-recommendations");
            t.setDaemon(true);
            t.start();
        });
        return result;
    }

    /**
     * Fire and forget form of {@link #requestRecommendationsAsync}.
     */
    public void trackRecommendationsAsync(RequestQueryInfo ri, NRecommendationPhase phase, boolean failure) {
        requestRecommendationsAsync(ri, phase, failure);
    }

    @Override
    public Map getRecommendations(RequestQueryInfo ri, NRecommendationPhase phase, boolean failure) {
        try {
            return c.getRecommendations(ri, phase, failure);
        } catch (Exception ex) {
            return null;
        }
    }

}
