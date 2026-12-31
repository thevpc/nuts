package net.thevpc.nuts.runtime.standalone.xtra.ps;

import net.thevpc.nuts.platform.NShellFamily;
import net.thevpc.nuts.cmdline.NCmdLine;
import net.thevpc.nuts.io.NPsInfo;
import net.thevpc.nuts.io.NpsStatus;
import net.thevpc.nuts.io.NpsType;
import net.thevpc.nuts.util.NBlankable;
import net.thevpc.nuts.util.NLiteral;
import net.thevpc.nuts.pipeline.NStream;
import net.thevpc.nuts.util.NStringUtils;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Iterator;

public class WindowsPs1Parser {
    // PERF-08: formatter is immutable and shared across all parsed rows
    private static final DateTimeFormatter START_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMddHHmm");

    public NStream<NPsInfo> parse(Reader reader) {
        BufferedReader br = new BufferedReader(reader);
        return NStream.ofIterator(new Iterator<NPsInfo>() {
            NPsInfo last = null;
            boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    return false;
                }
                last = readNext(br);
                if (last == null) {
                    closed = false;
                    try {
                        br.close();
                    } catch (IOException e) {
                        //
                    }
                    return false;
                }
                return true;
            }

            @Override
            public NPsInfo next() {
                return last;
            }
        });
    }

    private String[] readLine(BufferedReader r) {
        String line = null;
        try {
            line = r.readLine();
        } catch (IOException e) {
            return null;
            //throw new NIOException(e);
        }
        if (line == null) {
            return null;
        }
        String normalized = normalizeLine(line).trim();
        return new String[]{
                normalized,
                line,
        };
    }

    private NPsInfo readNext(BufferedReader r) {
        DefaultNPsInfoBuilder v = new DefaultNPsInfoBuilder();
        boolean empty = true;
        String line;
        while (true) {
            String[] unsafeLine = readLine(r);
            if (unsafeLine == null) {
                break;
            }
            line = unsafeLine[0];
            if (NBlankable.isBlank(line) && !empty) {
                return _build(v);
            }
            int x = line.indexOf(":");
            try {
                if (x > 0) {
                    String key = line.substring(0, x).trim();
                    String value = line.substring(x + 1).trim();
                    switch (key) {
                        case "VSZ": {
                            v.setVirtualMemorySize(NLiteral.of(value).asLong().orElse(0L));
                            empty = false;
                            break;
                        }
                        case "RSS": {
                            v.setResidentSetSize(NLiteral.of(value).asLong().orElse(0L));
                            empty = false;
                            break;
                        }
                        case "PID": {
                            v.setId(value);
                            empty = false;
                            break;
                        }
                        case "PPID": {
                            v.setParentPid(value);
                            empty = false;
                            break;
                        }
                        case "TIME": {
                            String normalized = value.replace(',', '.');
                            BigDecimal seconds = new BigDecimal(normalized);
                            long millis = seconds.multiply(BigDecimal.valueOf(1000)).longValueExact();
                            v.setTime(millis);
                            empty = false;
                            break;
                        }
                        case "STAT": {
                            switch (NStringUtils.strip(value).toLowerCase()) {
                                case "suspended": {
                                    v.setStatus(NpsStatus.SUSPENDED);
                                    break;
                                }
                                case "sleeping": {
                                    v.setStatus(NpsStatus.WAITING_FOR_EVENT);
                                    break;
                                }
                                case "running": {
                                    v.setStatus(NpsStatus.RUNNING);
                                    break;
                                }
                                case "idle": {
                                    v.setStatus(NpsStatus.IDLE);
                                    break;
                                }
                                default: {
                                    v.setStatus(NpsStatus.UNKNOWN);
                                    break;
                                }
                            }
                            empty = false;
                            break;
                        }
                        case "MEM": {
                            v.setPercentMem(NLiteral.of(value.replace(",", ".")).asDouble().orElse(0.0));
                            empty = false;
                            break;
                        }
                        case "USER": {
                            v.setUser(value);
                            empty = false;
                            break;
                        }
                        case "TTY": {
                            if ("N/A".equals(value)) {
                                //ignore
                            }
                            //
                            empty = false;
                            break;
                        }
                        case "START": {
                            if ("N/A".equals(value)) {
                                //ignore
                            } else {
                                // Parse the string into a LocalDateTime
                                LocalDateTime localDateTime = LocalDateTime.parse(value, START_FORMATTER);

                                // Convert LocalDateTime to Instant (Assuming UTC for simplicity)
                                v.setStartTime(localDateTime.atZone(ZoneId.systemDefault()).toInstant());
                            }
                            empty = false;
                            break;
                        }
                        case "COMMAND": {
                            StringBuilder sb = new StringBuilder();
                            sb.append(value);
                            while (true) {
                                unsafeLine = readLine(r);
                                if (unsafeLine == null) {
                                    break;
                                }
                                line = unsafeLine[0];
                                if (line.matches("TIME\\s*:\\s*[0-9]+,[0-9]+")) {
                                    break;
                                }
                                if (NBlankable.isBlank(line)) {
                                    break;
                                } else {
                                    sb.append(line);
                                }
                            }
                            setCommand(v, sb.toString());
                            empty = false;
                            break;
                        }
                        default: {
                        }

                    }
                }
            } catch (RuntimeException e) {
                throw e;
            }
        }
        if (empty) {
            return null;
        }
        return _build(v);
    }

    private NPsInfo _build(DefaultNPsInfoBuilder v) {
        v.setType(NpsType.PROCESS);
        return v.build();
    }

    private void setCommand(DefaultNPsInfoBuilder v, String line) {
        v.setCmdLine(line);
        try {
            v.setCmdLineArgs(NCmdLine.parse(line,NShellFamily.WIN_CMD).map(NCmdLine::toStringArray).orElse(null));
        } catch (Exception ex) {
            if (line.indexOf("\"\"") >= 0) {
                line = line.replace("\"\"", "\"");
                try {
                    v.setCmdLineArgs(NCmdLine.parse(line,NShellFamily.WIN_CMD,true).map(NCmdLine::toStringArray).orElse(null));
                } catch (Exception ex2) {
                    // just ignore
                }
            }
        }
        if (v.getCmdLineArgs() != null && v.getCmdLineArgs().length > 0) {
            String[] a = v.getCmdLineArgs();
            if (a.length > 0) {
                int x = Math.max(a[0].lastIndexOf("/"), a[0].lastIndexOf("\\"));
                if (x >= 0) {
                    v.setName(NStringUtils.stripToNull(a[0].substring(x + 1)));
                } else {
                    v.setName(NStringUtils.stripToNull(a[0]));
                }
            }
        } else {
            int x = Math.max(v.getCmdLine().lastIndexOf("/"), v.getCmdLine().lastIndexOf("\\"));
            if (x >= 0) {
                v.setName(NStringUtils.stripToNull(v.getCmdLine().substring(x + 1)));
            } else {
                v.setName(NStringUtils.stripToNull(v.getCmdLine()));
            }
        }
    }

    private String normalizeLine(String line) {
        String line0 = line;
        line = line.trim();
        if (line.isEmpty()) {
            return "";
        }
        line = line.replaceAll("\\p{C}", ""); // removes control characters
        line = line.replaceAll("\\s+", " ");  // optional: normalize whitespace
        StringBuilder sb = new StringBuilder();
        for (char c : line.toCharArray()) {
            if (c == 0) {
                //ignore
            } else {
                sb.append(c);
            }
        }
        String ss = sb.toString();
        int v = 0;
        for (char c : ss.toCharArray()) {
            if (c == ':') {
                v++;
            }
        }
        if (v >= 2) {

        }
        return ss;
    }
}
