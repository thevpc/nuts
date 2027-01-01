package net.thevpc.nuts.ext.sysinfo;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Small bounded process runner for OS sensor commands (never blocks longer than its timeout). */
public final class CommandRunner {
    private CommandRunner() {
    }

    public static String runForOutput(long timeoutMillis, String... command) {
        Result r = run(timeoutMillis, command);
        return r.ok() ? r.output() : null;
    }

    public static Result run(long timeoutMillis, String... command) {
        Process process = null;
        try {
            ProcessBuilder pb = new ProcessBuilder(command);
            pb.redirectErrorStream(true);
            process = pb.start();
            try {
                process.getOutputStream().close();
            } catch (IOException ignored) {
            }
            boolean finished = process.waitFor(Math.max(1, timeoutMillis), TimeUnit.MILLISECONDS);
            if (!finished) {
                process.destroyForcibly();
                process.waitFor(500, TimeUnit.MILLISECONDS);
                return new Result(-1, "", true);
            }
            byte[] bytes = readBounded(process.getInputStream(), 2 * 1024 * 1024);
            return new Result(process.exitValue(), new String(bytes, StandardCharsets.UTF_8), false);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            if (process != null) {
                process.destroyForcibly();
            }
            return new Result(-1, "", false);
        } catch (Exception e) {
            if (process != null) {
                process.destroyForcibly();
            }
            return new Result(-1, "", false);
        }
    }

    private static byte[] readBounded(InputStream in, int max) throws IOException {
        try (InputStream input = in) {
            byte[] buffer = new byte[8192];
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            int n;
            while ((n = input.read(buffer)) >= 0) {
                int allowed = Math.min(n, max - out.size());
                if (allowed > 0) {
                    out.write(buffer, 0, allowed);
                }
                if (out.size() >= max) {
                    break;
                }
            }
            return out.toByteArray();
        }
    }

    public record Result(int exitCode, String output, boolean timedOut) {
        public boolean ok() {
            return exitCode == 0 && !timedOut && output != null;
        }

        public List<String> lines() {
            List<String> result = new ArrayList<>();
            if (output == null) {
                return result;
            }
            for (String line : output.split("\\R")) {
                if (!line.isBlank()) {
                    result.add(line);
                }
            }
            return result;
        }
    }
}
