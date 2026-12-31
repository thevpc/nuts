/**
 * ====================================================================
 * vpc-common-io : common reusable library for
 * input/output
 * <br>
 * is a new Open Source Package Manager to help install packages and libraries
 * for runtime execution. Nuts is the ultimate companion for maven (and other
 * build managers) as it helps installing all package dependencies at runtime.
 * Nuts is not tied to java and is a good choice to share shell scripts and
 * other 'things' . It's based on an extensible architecture to help supporting
 * a large range of sub managers / repositories.
 * <br>
 * <p>
 * Copyright [2020] [thevpc] Licensed under the GNU LESSER GENERAL PUBLIC
 * LICENSE Version 3 (the "License"); you may not use this file except in
 * compliance with the License. You may obtain a copy of the License at
 * https://www.gnu.org/licenses/lgpl-3.0.en.html Unless required by applicable
 * law or agreed to in writing, software distributed under the License is
 * distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied. See the License for the specific language
 * governing permissions and limitations under the License.
 * <br> ====================================================================
 */
package net.thevpc.nuts.runtime.standalone.executor.system;

import net.thevpc.nuts.cmdline.DefaultNArg;
import net.thevpc.nuts.cmdline.NCmdLine;
import net.thevpc.nuts.cmdline.NCmdLineFormatStrategy;
import net.thevpc.nuts.command.NExecutionException;
import net.thevpc.nuts.core.NConstants;
import net.thevpc.nuts.platform.NShellFamily;
import net.thevpc.nuts.io.*;
import net.thevpc.nuts.log.NMsgIntent;
import net.thevpc.nuts.runtime.standalone.NWorkspaceProfilerImpl;
import net.thevpc.nuts.runtime.standalone.app.cmdline.NCmdLineShellOptions;
import net.thevpc.nuts.runtime.standalone.io.outputstream.BoundedOutputStream;
import net.thevpc.nuts.runtime.standalone.io.util.NSecretRedactor;
import net.thevpc.nuts.runtime.standalone.xtra.shell.NShellHelper;
import net.thevpc.nuts.runtime.standalone.util.CoreStringUtils;
import net.thevpc.nuts.text.*;
import net.thevpc.nuts.log.NLog;
import net.thevpc.nuts.time.NDuration;
import net.thevpc.nuts.util.*;

import java.io.*;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

public class ProcessBuilder2 {

    /** Environment variables whose values are safe to show in diagnostics. */
    private static final Set<String> SAFE_LOG_ENV = new HashSet<>(Arrays.asList(
            "PATH", "HOME", "USER", "USERNAME", "LANG", "LC_ALL", "TMPDIR", "TEMP", "TMP",
            "JAVA_HOME", "SHELL", "PWD", "TERM", "OS", "NUTS_WORKSPACE"
    ));

    private List<String> command = new ArrayList<>();
    private Map<String, String> env;
    private File directory;
    private boolean failFast;
    private boolean detach;
    private boolean nohup;
    private NDuration sleepDuration = NDuration.ofSeconds(1);

    private final NExecInput2 in = new NExecInput2(NExecInput.ofInherit());
    private final NExecOutput2 out = new NExecOutput2(NExecOutput.ofInherit());
    private final NExecOutput2 err = new NExecOutput2(NExecOutput.ofInherit());

    /// /////////////////// EXEC VARS

    private final ProcessBuilder base = new ProcessBuilder();
    private final List<PipeRunnable> pipesList = new ArrayList<>();
    private ExecutorService pipes = null;
    private int result;
    private Process proc;
    private Long pid;

    public ProcessBuilder2() {
    }

    /**
     * Start detached: launch the process through an OS background wrapper
     * ({@code nohup ... &} on POSIX, {@code cmd /c start /B} on Windows) with its
     * input/output/error redirected away from this process, then return immediately.
     */
    public ProcessBuilder2 setDetach(boolean detach) {
        this.detach = detach;
        return this;
    }

    /**
     * True detached launch: the child process is completely independent from this one (this process may
     * exit immediately) but keeps the inherited stdio/session so it can still use the terminal; no
     * {@code nohup} / SIGHUP shielding is applied.
     */
    public ProcessBuilder2 setNohup(boolean nohup) {
        this.nohup = nohup;
        return this;
    }

    private Process startNohupProcess() throws IOException {
        List<String> original = new ArrayList<>(base.command());
        ProcessBuilder dpb;
        String os = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT);
        if (os.contains("win")) {
            List<String> cmd = new ArrayList<>();
            cmd.add("cmd");
            cmd.add("/c");
            cmd.add("start");
            cmd.add("");
            cmd.add("/B");
            cmd.addAll(original);
            dpb = new ProcessBuilder(cmd);
        } else {
            List<String> cmd = new ArrayList<>();
            cmd.add("/bin/sh");
            cmd.add("-c");
            // "$@" preserves the exact argv; nohup + & + /dev/null fully disconnects the child.
            cmd.add("nohup \"$@\" </dev/null >/dev/null 2>&1 &");
            cmd.add("sh");
            cmd.addAll(original);
            dpb = new ProcessBuilder(cmd);
        }
        if (base.directory() != null) {
            dpb.directory(base.directory());
        }
        dpb.environment().putAll(base.environment());
        dpb.redirectInput(ProcessBuilder.Redirect.INHERIT);
        dpb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
        dpb.redirectError(ProcessBuilder.Redirect.INHERIT);
        return dpb.start();
    }

    private static String formatArg(String s) {
        DefaultNArg a = new DefaultNArg(s);
        StringBuilder sb = new StringBuilder();
        if (a.isKeyValue()) {
            if (a.isOption()) {
                sb.append(NText.ofStyled(NStringUtils.formatStringLiteral(a.key()), NTextStyle.option()));
                sb.append("=");
                sb.append(NStringUtils.formatStringLiteral(a.getStringValue().get()));
            } else {
                sb.append(NText.ofStyled(NStringUtils.formatStringLiteral(a.key()), NTextStyle.primary4()));
                sb.append("=");
                sb.append(NStringUtils.formatStringLiteral(a.getStringValue().get()));
            }
        } else {
            if (a.isOption()) {
                sb.append(NText.ofStyled(NStringUtils.formatStringLiteral(a.image()), NTextStyle.option()));
            } else {
                sb.append(NStringUtils.formatStringLiteral(a.image()));
            }
        }
        return sb.toString();
    }

    public long getProcessId() {
        if (pid != null) {
            return pid;
        }
        try {
            // Java 9+: the public API works on every platform (and under JPMS)
            java.lang.reflect.Method pidMethod = Process.class.getMethod("pid");
            Object value = pidMethod.invoke(proc);
            if (value instanceof Number) {
                pid = ((Number) value).longValue();
                return pid;
            }
        } catch (Exception ignored) {
            // Java 8 or restricted runtime: fall back to the JDK-internal fields
        }
        try {
            //for windows
            if (proc.getClass().getName().equals("java.lang.Win32Process") || proc.getClass().getName().equals("java.lang.ProcessImpl")) {
                Field f = proc.getClass().getDeclaredField("handle");
                f.setAccessible(true);
                long handle = f.getLong(proc);
//                Kernel32 kernel = Kernel32.INSTANCE;
//                WinNT.HANDLE hand = new WinNT.HANDLE();
//                hand.setPointer(Pointer.createConstant(handl));
//                pid = kernel.GetProcessId(hand);
            } else if (proc.getClass().getName().equals("java.lang.UNIXProcess")) {
                //for unix based operating systems
                Field f = proc.getClass().getDeclaredField("pid");
                f.setAccessible(true);
                return f.getLong(proc);
            }
        } catch (Exception anyException) {
            //ignore
        }
        return -1;
    }

    public NDuration getSleepDuration() {
        return sleepDuration;
    }

    public ProcessBuilder2 setSleepDuration(NDuration sleepDuration) {
        this.sleepDuration = sleepDuration;
        return this;
    }

    public Process getProc() {
        return proc;
    }

    public List<String> getCommand() {
        return command;
    }

    public ProcessBuilder2 setCommand(String... command) {
        setCommand(Arrays.asList(command));
        return this;
    }

    public ProcessBuilder2 setCommand(List<String> command) {
        this.command = command == null ? null : new ArrayList<>(command);
        return this;
    }

    public ProcessBuilder2 addCommand(String... command) {
        if (this.command == null) {
            this.command = new ArrayList<>();
        }
        this.command.addAll(Arrays.asList(command));
        return this;
    }

    public ProcessBuilder2 addCommand(List<String> command) {
        if (this.command == null) {
            this.command = new ArrayList<>();
        }
        this.command.addAll(command);
        return this;
    }

    public Map<String, String> getEnv() {
        return env;
    }

    public ProcessBuilder2 setEnv(Map<String, String> env) {
        this.env = env == null ? null : new HashMap<>(env);
        return this;
    }

    public ProcessBuilder2 addEnv(Map<String, String> env) {
        if (env != null) {
            if (this.env == null) {
                this.env = new HashMap<>(env);
            } else {
                this.env.putAll(env);
            }
        }
        return this;
    }

    public ProcessBuilder2 setEnv(String k, String val) {
        if (env == null) {
            env = new HashMap<>();
        }
        env.put(k, val);
        return this;
    }

    public File getDirectory() {
        return directory;
    }

    public ProcessBuilder2 setDirectory(File directory) {
        this.directory = directory;
        return this;
    }

    /// /////////////// OUT

    public NExecInput getIn() {
        return in.base;
    }

    public ProcessBuilder2 setIn(NExecInput in) {
        this.in.base = in == null ? NExecInput.ofInherit() : in;
        return this;
    }

    public NExecOutput getOut() {
        return out.base;
    }

    public ProcessBuilder2 setOut(NExecOutput out) {
        this.out.base = out == null ? NExecOutput.ofInherit() : out;
        return this;
    }

    public NExecOutput getErr() {
        return err.base;
    }

    public ProcessBuilder2 setErr(NExecOutput err) {
        this.err.base = err == null ? NExecOutput.ofInherit() : err;
        return this;
    }

    /// /////////////// RESULTS

    public byte[] getOutputBytes() {
        return out.base.resultBytes();
    }

    public byte[] getErrorBytes() {
        switch (err.base.type()) {
            case REDIRECT: {
                return getOutputBytes();
            }
        }
        return err.base.resultBytes();
    }

    public String getOutputString() {
        return new String(getOutputBytes());
    }

    public String getErrorString() {
        return new String(getErrorBytes());
    }

    public ProcessBuilder2 start() throws IOException {
        if (proc != null) {
            throw new NIllegalStateException(NMsg.ofP("already started"));
        }
        NLog.of(ProcessBuilder2.class).log(
                NMsg.ofNtf(NText.ofCode("system", getCommandString())).asFinest().withIntent(NMsgIntent.START)
        );
        switch (in.base.type()) {
            case PIPE:
            case STREAM:
            case NULL: {
                base.redirectInput(ProcessBuilder.Redirect.PIPE);
                break;
            }

            case PATH: {
                NPath path = in.base.path();
                Path file = path.toPath().get();
                if (file == null) {
                    in.tempPath = NPath.ofTempFile();
                    in.file = in.tempPath.toFile().get();
                    path.copyTo(in.tempPath);
                } else {
                    in.file = file.toFile();
                }
                base.redirectInput(ProcessBuilder.Redirect.from(in.file));
            }
            case INHERIT: {
                base.redirectInput(ProcessBuilder.Redirect.INHERIT);
                break;
            }
            case GRAB_STREAM:
            case GRAB_FILE:
            case REDIRECT: {
                throw new NIllegalArgumentException(NMsg.ofC("unsupported in mode : %s", in.base.type()));
            }
        }

        switch (out.base.type()) {
            case PIPE:
            case STREAM:
            case NULL: {
                base.redirectOutput(ProcessBuilder.Redirect.PIPE);
                break;
            }
            case INHERIT: {
                base.redirectOutput(ProcessBuilder.Redirect.INHERIT);
                break;
            }
            case GRAB_STREAM: {
                base.redirectOutput(ProcessBuilder.Redirect.PIPE);
                out.tempStream =
                        (out.base.maxBytes() > 0 || out.base.maxLines() > 0) ?
                                new BoundedOutputStream((int) out.base.maxBytes(), (int) out.base.maxLines()) :
                        new ByteArrayOutputStream();
                break;
            }
            case GRAB_FILE: {
                out.tempPath = NPath.ofTempFile();
                out.file = out.tempPath.toFile().get();
                base.redirectOutput(ProcessBuilder.Redirect.to(out.file));
            }
            break;
            case PATH: {
                NPath path = out.base.path();
                Path file = path.toPath().get();
                Set<NPathOption> options = out.base.options().stream().filter(Objects::nonNull).collect(Collectors.toSet());
                if (file == null) {
                    base.redirectOutput(ProcessBuilder.Redirect.PIPE);
                    out.tempStream = out.base.path().getOutputStream(options.toArray(new NPathOption[0]));
                } else {
                    if (options.isEmpty()) {
                        out.file = file.toFile();
                        base.redirectOutput(ProcessBuilder.Redirect.to(out.file));
                    } else if (options.size() == 1 && options.contains(NPathOption.APPEND)) {
                        out.file = file.toFile();
                        base.redirectOutput(ProcessBuilder.Redirect.appendTo(out.file));
                    } else {
                        base.redirectOutput(ProcessBuilder.Redirect.PIPE);
                        out.tempStream = out.base.path().getOutputStream(options.toArray(new NPathOption[0]));
                    }
                }
                break;
            }
            case REDIRECT: {
                throw new NIllegalArgumentException(NMsg.ofC("unsupported in mode : %s", out.base.type()));
            }
        }

        switch (err.base.type()) {
            case PIPE:
            case STREAM:
            case NULL: {
                base.redirectError(ProcessBuilder.Redirect.PIPE);
                break;
            }
            case INHERIT: {
                base.redirectError(ProcessBuilder.Redirect.INHERIT);
                break;
            }
            case GRAB_STREAM: {
                base.redirectError(ProcessBuilder.Redirect.PIPE);
                err.tempStream =
                        (err.base.maxBytes() > 0 || err.base.maxLines() > 0) ?
                                new BoundedOutputStream((int) err.base.maxBytes(), (int) err.base.maxLines()) :
                                new ByteArrayOutputStream();
                break;
            }
            case GRAB_FILE: {
                err.tempPath = NPath.ofTempFile();
                err.file = err.tempPath.toFile().get();
                base.redirectError(ProcessBuilder.Redirect.to(err.file));
            }
            break;
            case PATH: {
                NPath path = err.base.path();
                Path file = path.toPath().get();
                Set<NPathOption> options = err.base.options().stream().filter(Objects::nonNull).collect(Collectors.toSet());
                if (file == null) {
                    base.redirectError(ProcessBuilder.Redirect.PIPE);
                    err.tempStream = err.base.path().getOutputStream(options.toArray(new NPathOption[0]));
                } else {
                    if (options.isEmpty()) {
                        err.file = file.toFile();
                        base.redirectError(ProcessBuilder.Redirect.to(err.file));
                    } else if (options.size() == 1 && options.contains(NPathOption.APPEND)) {
                        err.file = file.toFile();
                        base.redirectError(ProcessBuilder.Redirect.appendTo(err.file));
                    } else {
                        base.redirectError(ProcessBuilder.Redirect.PIPE);
                        err.tempStream = err.base.path().getOutputStream(options.toArray(new NPathOption[0]));
                    }
                }
                break;
            }
            case REDIRECT: {
                base.redirectErrorStream(true);
                break;
            }
        }

        base.directory(directory);
        base.command(command);
        Map<String, String> environment = base.environment();
        if (env != null) {
            for (Map.Entry<String, String> e : env.entrySet()) {
                String k = e.getKey();
                String v = e.getValue();
                if (k != null) {
                    if (v == null) {
                        v = "";
                    }
                    environment.put(k, v);
                }
            }
        }
        applyExecDepth(environment);
        // detach: plain independent background process; nohup: shell background wrapper with SIGHUP ignored
        proc = nohup ? startNohupProcess() : base.start();
        return this;
    }

    /**
     * Refuses to spawn when this chain has already re-entered itself {@code NUTS_EXEC_MAX_DEPTH}
     * times (a launcher script named like the command it launches re-runs nuts for ever, see
     * {@link NExecDepth}), and otherwise declares the child's depth in its environment. Every local
     * spawn goes through this method, so the counter is kept whatever the executor is (system,
     * java, detached).
     */
    private void applyExecDepth(Map<String, String> environment) {
        try {
            NExecDepth.applyTo(environment);
        } catch (NExecDepthException ex) {
            PrintStream err = System.err;
            err.println("NUTS: process stack overflow error");
            err.println("command '" + getCommandString() + "' would be the " + ex.getDepth()
                    + "-th nested process (maximum " + ex.getMaxDepth() + ").");
            err.println("It is very likely that a launcher resolves back to itself: a script on PATH named like the nuts command it launches, creating an infinite process creation recursion.");
            err.println("Set " + NConstants.Env.NUTS_EXEC_MAX_DEPTH + " to allow a deeper chain (hard cap " + NExecDepth.HARD_MAX_DEPTH + ").");
            err.flush();
            System.exit(233);
        }
    }

    public ProcessBuilder2 waitFor() throws IOException {
        if (proc == null) {
            start();
        }
        if (proc == null) {
            throw new IOException("Not started");
        }
        long ppid = getProcessId();
        String procString = NPath.of(command.get(0)).name()
                + "-" + (ppid < 0 ? ("unknown-pid" + -ppid) : String.valueOf(ppid));
        // SEC-19: pipe names end up in logs; never embed raw credentials there
        String cmdStr = NSecretRedactor.redact(String.join(" ", command));
        switch (in.base.type()) {
            case NULL: {
                String pname = "pipe-in-proc-" + procString;
                in.termIn = createNonBlockingInput(NullInputStream.INSTANCE, pname, true);
                PipeRunnable t = NSysExecUtils.pipe(pname, cmdStr, "in", in.termIn, proc.getOutputStream());
                if (pipes == null) {
                    pipes = Executors.newCachedThreadPool();
                }
                pipes.submit(t);
                pipesList.add(t);
                break;
            }
            case STREAM: {
                String pname = "pipe-in-proc-" + procString;
                in.termIn = createNonBlockingInput(in.base.inputStream(), pname, true);
                PipeRunnable t = NSysExecUtils.pipe(pname, cmdStr, "in", in.termIn, proc.getOutputStream());
                if (pipes == null) {
                    pipes = Executors.newCachedThreadPool();
                }
                pipes.submit(t);
                pipesList.add(t);
                break;
            }
        }
        switch (out.base.type()) {
            case NULL: {
                String pname = "pipe-out-proc-" + procString;
                NNonBlockingInputStream procInput = createNonBlockingInput(proc.getInputStream(), pname, false);
                PipeRunnable t = NSysExecUtils.pipe(pname, cmdStr, "out", procInput,
                        NIO.ofNullRawOutputStream()
                );
                if (pipes == null) {
                    pipes = Executors.newCachedThreadPool();
                }
                pipes.submit(t);
                pipesList.add(t);
                break;
            }
            case STREAM: {
                String pname = "pipe-out-proc-" + procString;
                NNonBlockingInputStream procInput = createNonBlockingInput(proc.getInputStream(), pname, false);
                PipeRunnable t = NSysExecUtils.pipe(pname, cmdStr, "out", procInput, out.base.outputStream());
                if (pipes == null) {
                    pipes = Executors.newCachedThreadPool();
                }
                pipes.submit(t);
                pipesList.add(t);
                break;
            }
            case GRAB_STREAM: {
                String pname = "pipe-out-proc-" + procString;
                NNonBlockingInputStream procInput = createNonBlockingInput(proc.getInputStream(), pname, false);
                PipeRunnable t = NSysExecUtils.pipe(pname, cmdStr, "out", procInput, out.tempStream);
                if (pipes == null) {
                    pipes = Executors.newCachedThreadPool();
                }
                pipes.submit(t);
                pipesList.add(t);
                break;
            }
            case PATH: {
                if (out.tempStream != null) {
                    //this happens when the path is not local
                    String pname = "pipe-out-proc-" + procString;
                    NNonBlockingInputStream procInput = createNonBlockingInput(proc.getInputStream(), pname, false);
                    PipeRunnable t = NSysExecUtils.pipe(pname, cmdStr, "out", procInput, out.tempStream);
                    if (pipes == null) {
                        pipes = Executors.newCachedThreadPool();
                    }
                    pipes.submit(t);
                    pipesList.add(t);
                }
                break;
            }
        }
        switch (err.base.type()) {
            case STREAM: {
                String pname = "pipe-err-proc-" + procString;
                NNonBlockingInputStream procInput = createNonBlockingInput(proc.getErrorStream(), pname, false);
                PipeRunnable t = NSysExecUtils.pipe(pname, cmdStr, "err", procInput, err.base.outputStream());
                if (pipes == null) {
                    pipes = Executors.newCachedThreadPool();
                }
                pipes.submit(t);
                pipesList.add(t);
                break;
            }
            case GRAB_STREAM: {
                String pname = "pipe-err-proc-" + procString;
                NNonBlockingInputStream procInput = createNonBlockingInput(proc.getErrorStream(), pname, false);
                PipeRunnable t = NSysExecUtils.pipe(pname, cmdStr, "err", procInput, err.tempStream);
                if (pipes == null) {
                    pipes = Executors.newCachedThreadPool();
                }
                pipes.submit(t);
                pipesList.add(t);
                break;
            }
            case PATH: {
                if (err.tempStream != null) {
                    //this happens when the path is not local
                    String pname = "pipe-err-proc-" + procString;
                    NNonBlockingInputStream procInput = createNonBlockingInput(proc.getErrorStream(), pname, false);
                    PipeRunnable t = NSysExecUtils.pipe(pname, cmdStr, "err", procInput, err.tempStream);
                    if (pipes == null) {
                        pipes = Executors.newCachedThreadPool();
                    }
                    pipes.submit(t);
                    pipesList.add(t);
                }
                break;
            }
        }
        if (in.termIn != null || pipesList.isEmpty()) {
            while (proc.isAlive()) {
                if (in.termIn != null) {
                    if (!in.termIn.hasMoreBytes() && in.termIn.available() == 0) {
                        in.termIn.close();
                        in.termIn = null;
                    }
                }
                boolean allFinished = true;
                for (PipeRunnable pipe : pipesList) {
                    if (!pipe.isStopped()) {
                        allFinished = false;
                    } else {
                        pipe.getOut().close();
                    }
                }
                if (allFinished) {
                    break;
                }
                if (sleepDuration !=null) {
                    long millis = sleepDuration.toMillis();
                    if(millis>0) {
                        NWorkspaceProfilerImpl.sleep(millis, "ProcessBuilder2::waitFor");
                    }
                }
            }
        }
        try {
            while (true) {
                boolean b = proc.waitFor(10, TimeUnit.SECONDS);
                if (b) {
                    break;
                }
//                long now = System.currentTimeMillis();
//                boolean someRunning = false;
//                for (PipeRunnable pipeRunnable : pipesList) {
//                    NNonBlockingInputStreamAdapter i = (NNonBlockingInputStreamAdapter) pipeRunnable.getIn();
//                    if (now - i.getLastReadTime() < 30000) {
//                        someRunning = true;
//                    }
//                }
//                if (!someRunning) {
//                    for (PipeRunnable pipeRunnable : pipesList) {
//                        NNonBlockingInputStreamAdapter i = (NNonBlockingInputStreamAdapter) pipeRunnable.getIn();
//                        if (now - i.getLastReadTime() >= 30000) {
//                            //force close
//                            i.close();
//                        }
//                    }
//                }
            }
            result = proc.exitValue();
        } catch (InterruptedException e) {
            throw new IOException(CoreStringUtils.exceptionToString(e));
        }

        // the child has exited : close its stdin so an input pump cannot block
        try {
            if (proc.getOutputStream() != null) proc.getOutputStream().close();
        } catch (Exception ignored) {
        }
        if (pipes != null) {
            // let the pump threads drain the last bytes of a short-lived child before
            // closing its streams; otherwise the final output can be lost (the pump
            // may not have been scheduled yet when the child exits)
            for (PipeRunnable pipe : pipesList) {
                pipe.requestStop();
            }
            pipes.shutdown();
            try {
                pipes.awaitTermination(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                throw new NUnexpectedException(NMsg.ofP("unable to await termination"));
            }
        }
        try {
            if (proc.getInputStream() != null) proc.getInputStream().close();
        } catch (Exception ignored) {
        }
        try {
            if (proc.getErrorStream() != null) proc.getErrorStream().close();
        } catch (Exception ignored) {
        }
        switch (out.base.type()) {
            case PATH: {
                if (out.tempStream != null) {
                    out.tempStream.close();
                }
                break;
            }
            case GRAB_STREAM: {
                out.tempStream.close();
                out.base.result(NInputSource.of(((ByteArrayOutputStream) out.tempStream).toByteArray()));
                break;
            }
            case GRAB_FILE: {
                if (out.tempPath != null) {
                    out.tempStream.close();
                    out.tempPath.userTemporary(true);
                    out.tempPath.deleteOnDispose(true);
                    out.base.result(out.tempPath);
                }
                break;
            }
        }
        switch (err.base.type()) {
            case PATH: {
                if (err.tempStream != null) {
                    err.tempStream.close();
                }
                break;
            }
            case GRAB_STREAM: {
                err.tempStream.close();
                err.base.result(NInputSource.of(((ByteArrayOutputStream) err.tempStream).toByteArray()));
                break;
            }
            case GRAB_FILE: {
                if (err.tempPath != null) {
                    err.tempStream.close();
                    err.tempPath.userTemporary(true);
                    err.tempPath.deleteOnDispose(true);
                    err.base.result(err.tempPath);
                }
                break;
            }
        }
        if (result != NExecutionException.SUCCESS) {
            if (isFailFast()) {
                if (base.redirectErrorStream()) {
                    if (out.base.type() == NRedirectType.GRAB_FILE || out.base.type() == NRedirectType.GRAB_STREAM) {
                        throw new NExecutionException(
                                NMsg.ofC("process execution failed with code %d and message : %s. Command was %s", result, getOutputString(),
                                        safeCommandString()),
                                result);
                    }
                } else {
                    if (err.base.type() == NRedirectType.GRAB_FILE || err.base.type() == NRedirectType.GRAB_STREAM) {
                        throw new NExecutionException(
                                NMsg.ofC("process execution failed with code %d and message : %s. Command was %s", result, getOutputString(),
                                        safeCommandString()),
                                result);
                    }
                    if (out.base.type() == NRedirectType.GRAB_FILE || out.base.type() == NRedirectType.GRAB_STREAM) {
                        throw new NExecutionException(NMsg.ofC(
                                "process execution failed with code %d and message : %s. Command was %s", result, getOutputString(),
                                safeCommandString()
                        ), result);
                    }
                }
                throw new NExecutionException(NMsg.ofC("process execution failed with code %d. Command was %s", result,
                        safeCommandString()
                ), result);
            }
        }
        return this;
    }

    private NNonBlockingInputStream createNonBlockingInput(InputStream proc, String pname, boolean closeFast) {
        return NInputSourceBuilder.of(proc)
                .metadata(new DefaultNContentMetadata().message(NMsg.ofP(pname)))
                .createNonBlockingInputStream();
    }

    public int getResult() {
        return result;
    }

    public Process getProcess() {
        return proc;
    }

    public String getCommandString() {
        return getCommandString(null);
    }

    public String getCommandString(CommandStringFormat f) {
        List<String> fullCommandString = new ArrayList<>();
        File ff = getDirectory();
        if (ff == null) {
            ff = new File(".");
        }
        try {
            ff = ff.getCanonicalFile();
        } catch (Exception ex) {
            ff = ff.getAbsoluteFile();
        }
        fullCommandString.add("cwd=" + ff.getPath());
        if (env != null) {
            for (Map.Entry<String, String> e : env.entrySet()) {
                String k = e.getKey();
                String v = e.getValue();
                if (k == null) {
                    k = "";
                }
                if (v == null) {
                    v = "";
                }
                if (f != null) {
                    if (!f.acceptEnvName(k, v)) {
                        continue;
                    }
                    String k2 = f.replaceEnvName(k, v);
                    if (k2 != null) {
                        k = k2;
                    }
                    String v2 = f.replaceEnvValue(k, v);
                    if (v2 != null) {
                        v = v2;
                    }
                }
                fullCommandString.add(k + "=" + v);
            }
        }
        for (int i = 0; i < command.size(); i++) {
            String s = command.get(i);
            if (f != null) {
                if (!f.acceptArgument(i, s)) {
                    continue;
                }
                String k2 = f.replaceArgument(i, s);
                if (k2 != null) {
                    s = k2;
                }
            }
            fullCommandString.add(s);
        }
        StringBuilder sb = new StringBuilder()
                .append(
                        NShellHelper.of(NShellFamily.current())
                                .escapeArguments(fullCommandString.toArray(new String[0]),
                                        new NCmdLineShellOptions()
                                                .setExpectEnv(true)
                                                .setFormatStrategy(NCmdLineFormatStrategy.SUPPORT_QUOTES)
                                )
                );

        switch (out.base.type()) {
            case PATH: {
                if (out.base.options().stream().anyMatch(x -> x == NPathOption.APPEND)) {
                    sb.append(" >> ");
                } else {
                    sb.append(" > ");
                }
                sb.append(NStringUtils.formatStringLiteral(out.base.path().toString()));
                break;
            }
        }

        switch (out.base.type()) {
            case REDIRECT:
                sb.append(" 2>&1");
                break;
            case PATH:
                if (err.base.options().stream().anyMatch(x -> x == NPathOption.APPEND)) {
                    sb.append(" 2>> ");
                } else {
                    sb.append(" 2> ");
                }
                sb.append(NStringUtils.formatStringLiteral(err.base.path().toString()));
                break;
        }

        switch (out.base.type()) {
            case PATH:
                sb.append(" < ").append(NStringUtils.formatStringLiteral(out.base.path().toString()));
                break;
        }
        return sb.toString();
    }

    public String getFormattedCommandString() {
        return getFormattedCommandString(null);
    }

    private String escape(String f) {
        return NText.ofPlain(f).toString();
    }

    public String getFormattedCommandString(CommandStringFormat f) {
//        NutsFormatManager tf = session.formats();
//        StringBuilder sb = new StringBuilder();
        File ff = getDirectory();
        if (ff == null) {
            ff = new File(".");
        }
        try {
            ff = ff.getCanonicalFile();
        } catch (Exception ex) {
            ff = ff.getAbsoluteFile();
        }
        List<String> fullCommandString = new ArrayList<>();
        fullCommandString.add("cwd=" + ff.getPath());
        if (env != null) {
            for (Map.Entry<String, String> e : env.entrySet()) {
                String k = e.getKey();
                String v = e.getValue();
                if (k == null) {
                    k = "";
                }
                if (v == null) {
                    v = "";
                }
                if (f != null) {
                    if (!f.acceptEnvName(k, v)) {
                        continue;
                    }
                    String k2 = f.replaceEnvName(k, v);
                    if (k2 != null) {
                        k = k2;
                    }
                    String v2 = f.replaceEnvValue(k, v);
                    if (v2 != null) {
                        v = v2;
                    }
                }
                fullCommandString.add(k + "=" + v);
            }
        }
        boolean commandFirstTokenVisited = false;
        for (int i = 0; i < command.size(); i++) {
            String s = command.get(i);
            if (f != null) {
                if (!f.acceptArgument(i, s)) {
                    continue;
                }
                String k2 = f.replaceArgument(i, s);
                if (k2 != null) {
                    s = k2;
                }
            }
            fullCommandString.add(s);
        }
        NTextBuilder sb = NText.ofBlank().builder()
                .append(NText.ofCode("system",
                        NShellHelper.of(NShellFamily.current())
                                .escapeArguments(fullCommandString.toArray(new String[0]),
                                        new NCmdLineShellOptions()
                                                .setFormatStrategy(NCmdLineFormatStrategy.SUPPORT_QUOTES)
                                                .setExpectEnv(true)
                                )
                ));
        switch (out.base.type()) {
            case PATH: {
                sb.append(" ");
                if (out.base.options().stream().anyMatch(x -> x == NPathOption.APPEND)) {
                    sb.append(">>", NTextStyle.separator());
                } else {
                    sb.append(">", NTextStyle.separator());
                }
                sb.append(" ");
                sb.append(out.base.path());
                break;
            }
        }

        switch (err.base.type()) {
            case PATH: {
                sb.append(" ");
                if (out.base.options().stream().anyMatch(x -> x == NPathOption.APPEND)) {
                    sb.append(">>", NTextStyle.separator());
                } else {
                    sb.append(">", NTextStyle.separator());
                }
                sb.append(" ");
                sb.append(err.base.path(), NTextStyle.path());
                break;
            }
            case REDIRECT: {
                sb.append(" ");
                sb.append("2", NTextStyle.number());
                sb.append(">", NTextStyle.separator());
                sb.append("&1", NTextStyle.number());
                break;
            }
        }
        switch (in.base.type()) {
            case PATH: {
                sb.append(" ");
                sb.append("<", NTextStyle.separator());
                sb.append(" ");
                sb.append(in.base.path(), NTextStyle.path());
                break;
            }
        }

        return sb.toString();
    }

    public boolean isFailFast() {
        return failFast;
    }

    public ProcessBuilder2 failFast(boolean failFast) {
        this.failFast = failFast;
        return this;
    }


    private String safeCommandString() {
        return NSecretRedactor.redact(String.valueOf(NCmdLine.of(getCommand())));
    }

    private Map<String, String> safeEnv() {
        Map<String, String> result = new LinkedHashMap<>();
        if (env != null) {
            for (Map.Entry<String, String> e : env.entrySet()) {
                String key = e.getKey();
                result.put(key, key != null && SAFE_LOG_ENV.contains(key) ? e.getValue() : "***");
            }
        }
        return result;
    }

    @Override
    public String toString() {
        return "ProcessBuilder2{"
                + "command=" + safeCommandString()
                + ", env=" + safeEnv()
                + ", directory=" + directory
                + ", failFast=" + failFast
                + ", sleepMillis=" + sleepDuration
                + ", in=" + in
                + ", out=" + out
                + ", err=" + err
                + ", result=" + result
                + ", pid=" + getProcessId()
                + '}';
    }

    public interface CommandStringFormat {

        default boolean acceptArgument(int argIndex, String arg) {
            return true;
        }

        default String replaceArgument(int argIndex, String arg) {
            return null;
        }

        default boolean acceptEnvName(String envName, String envValue) {
            return true;
        }

        default boolean acceptRedirectInput() {
            return true;
        }

        default boolean acceptRedirectOutput() {
            return true;
        }

        default boolean acceptRedirectError() {
            return true;
        }

        default String replaceEnvName(String envName, String envValue) {
            return null;
        }

        default String replaceEnvValue(String envName, String envValue) {
            return null;
        }
    }

}
