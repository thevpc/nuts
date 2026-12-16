package net.thevpc.nuts.runtime.standalone.xtra.web;

import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Minimal {@link HttpURLConnection} implementation for methods the JDK connection refuses to
 * send, notably {@code PATCH} (the reflective {@code method} field is no longer accessible on
 * modular JDKs).
 * <p>
 * Only the surface used by {@link DefaultNHttpClient} is implemented: request method, headers,
 * streaming body with a known or buffered length, response code/message/headers and body
 * (content-length, chunked or read-to-EOF). TLS uses the platform trust store with hostname
 * verification and SNI. Redirects are not followed here; the caller sends the final URL, which
 * is the case for REST API mutations.
 *
 * @author thevpc
 * @since 1.2.0
 */
final class RawHttpURLConnection extends HttpURLConnection {

    private final Map<String, List<String>> requestHeaders = new LinkedHashMap<>();

    private Socket socket;
    private InputStream responseBody;
    private ByteArrayOutputStream bufferedRequest;
    private OutputStream requestStream;
    private boolean requestHeadWritten;
    private int responseCode = -1;
    private String responseMessage = "";
    private Map<String, List<String>> responseHeaders = new LinkedHashMap<>();
    private long contentLength = -1;
    private long streamingContentLength = -1;

    RawHttpURLConnection(URL url) {
        super(url);
    }

    // ------------------------------------------------------------- overrides

    @Override
    public void connect() throws IOException {
        if (connected) {
            return;
        }
        URL url = getURL();
        String host = url.getHost();
        boolean https = "https".equalsIgnoreCase(url.getProtocol());
        int port = url.getPort() > 0 ? url.getPort() : (https ? 443 : 80);
        socket = openSocket(host, port, https);
        connected = true;
    }

    @Override
    public void disconnect() {
        closeQuietly(responseBody);
        closeQuietly(socket);
        responseBody = null;
        socket = null;
        connected = false;
    }

    @Override
    public boolean usingProxy() {
        return false;
    }

    @Override
    public void setRequestMethod(String method) {
        this.method = method == null ? "GET" : method.toUpperCase(Locale.ROOT);
    }

    @Override
    public void setRequestProperty(String key, String value) {
        if (key == null) {
            return;
        }
        List<String> values = new ArrayList<>();
        values.add(value);
        requestHeaders.put(key, values);
    }

    @Override
    public void addRequestProperty(String key, String value) {
        if (key == null) {
            return;
        }
        requestHeaders.computeIfAbsent(key, k -> new ArrayList<>()).add(value);
    }

    @Override
    public String getRequestProperty(String key) {
        List<String> values = requestHeaders.get(key);
        return values == null || values.isEmpty() ? null : values.get(0);
    }

    @Override
    public Map<String, List<String>> getRequestProperties() {
        return requestHeaders;
    }

    @Override
    public void setFixedLengthStreamingMode(int contentLength) {
        this.streamingContentLength = contentLength;
    }

    @Override
    public void setFixedLengthStreamingMode(long contentLength) {
        this.streamingContentLength = contentLength;
    }

    @Override
    public void setChunkedStreamingMode(int chunklen) {
        // buffered: the length is computed before sending
    }

    @Override
    public OutputStream getOutputStream() throws IOException {
        if (requestStream != null) {
            return requestStream;
        }
        if (streamingContentLength >= 0) {
            connect();
            writeRequestHead(streamingContentLength);
            OutputStream raw = socket.getOutputStream();
            requestStream = new FilterOutputStream(raw) {
                @Override
                public void close() throws IOException {
                    flush();
                }
            };
        } else {
            bufferedRequest = new ByteArrayOutputStream();
            requestStream = bufferedRequest;
        }
        return requestStream;
    }

    @Override
    public int getResponseCode() throws IOException {
        if (responseCode >= 0) {
            return responseCode;
        }
        sendRequest();
        InputStream in = new BufferedInputStream(socket.getInputStream());
        String statusLine = readLine(in);
        if (statusLine == null || statusLine.isEmpty()) {
            throw new IOException("empty HTTP response");
        }
        parseStatus(statusLine);
        String line;
        while ((line = readLine(in)) != null && !line.isEmpty()) {
            int colon = line.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String name = line.substring(0, colon).trim();
            String value = line.substring(colon + 1).trim();
            responseHeaders.computeIfAbsent(name, k -> new ArrayList<>()).add(value);
        }
        String status = "HTTP/1.1 " + responseCode + " " + responseMessage;
        Map<String, List<String>> withStatus = new LinkedHashMap<>();
        withStatus.put(null, Collections.singletonList(status));
        withStatus.putAll(responseHeaders);
        responseHeaders = withStatus;
        String transferEncoding = firstHeader("Transfer-Encoding");
        String lengthHeader = firstHeader("Content-Length");
        byte[] body;
        if (method.equals("HEAD") || responseCode == 204 || responseCode == 304) {
            body = new byte[0];
        } else if (transferEncoding != null
                && transferEncoding.toLowerCase(Locale.ROOT).contains("chunked")) {
            body = readChunked(in);
        } else if (lengthHeader != null) {
            contentLength = parseLong(lengthHeader, -1);
            body = readExactly(in, contentLength < 0 ? 0 : (int) contentLength);
        } else {
            body = readToEnd(in);
            contentLength = body.length;
        }
        responseBody = new ByteArrayInputStream(body);
        return responseCode;
    }

    @Override
    public String getResponseMessage() throws IOException {
        getResponseCode();
        return responseMessage;
    }

    @Override
    public Map<String, List<String>> getHeaderFields() {
        ensureResponse();
        return responseHeaders;
    }

    @Override
    public String getHeaderField(String name) {
        ensureResponse();
        return firstHeader(name);
    }

    @Override
    public String getHeaderFieldKey(int n) {
        ensureResponse();
        List<String> keys = new ArrayList<>(responseHeaders.keySet());
        return n >= 0 && n < keys.size() ? keys.get(n) : null;
    }

    @Override
    public String getHeaderField(int n) {
        ensureResponse();
        List<String> keys = new ArrayList<>(responseHeaders.keySet());
        if (n < 0 || n >= keys.size()) {
            return null;
        }
        List<String> values = responseHeaders.get(keys.get(n));
        return values == null || values.isEmpty() ? null : values.get(0);
    }

    @Override
    public long getContentLengthLong() {
        ensureResponse();
        String header = firstHeader("Content-Length");
        return header == null ? contentLength : parseLong(header, contentLength);
    }

    @Override
    public int getContentLength() {
        long length = getContentLengthLong();
        return length > Integer.MAX_VALUE ? -1 : (int) length;
    }

    @Override
    public InputStream getInputStream() throws IOException {
        getResponseCode();
        if (responseCode >= 400) {
            throw new IOException("HTTP " + responseCode);
        }
        return responseBody;
    }

    @Override
    public InputStream getErrorStream() {
        ensureResponse();
        return responseCode >= 400 ? responseBody : null;
    }

    // ------------------------------------------------------------ internals

    private void ensureResponse() {
        if (responseCode >= 0) {
            return;
        }
        try {
            getResponseCode();
        } catch (IOException ex) {
            throw new IllegalStateException("cannot read HTTP response from " + getURL(), ex);
        }
    }

    private void sendRequest() throws IOException {
        if (requestHeadWritten) {
            if (requestStream != null) {
                requestStream.flush();
            }
        } else {
            byte[] body = bufferedRequest == null ? new byte[0] : bufferedRequest.toByteArray();
            connect();
            writeRequestHead(doOutput ? body.length : -1);
            if (body.length > 0) {
                socket.getOutputStream().write(body);
            }
        }
        socket.getOutputStream().flush();
    }

    private void writeRequestHead(long length) throws IOException {
        StringBuilder head = new StringBuilder();
        String path = getURL().getFile();
        if (path == null || path.isEmpty()) {
            path = "/";
        }
        head.append(method).append(' ').append(path).append(" HTTP/1.1\r\n");
        head.append("Host: ").append(hostHeader()).append("\r\n");
        head.append("Connection: close\r\n");
        head.append("Accept-Encoding: identity\r\n");
        for (Map.Entry<String, List<String>> e : requestHeaders.entrySet()) {
            String name = e.getKey();
            String lower = name.toLowerCase(Locale.ROOT);
            if (lower.equals("host") || lower.equals("connection")
                    || lower.equals("content-length") || lower.equals("accept-encoding")) {
                continue;
            }
            for (String value : e.getValue()) {
                head.append(name).append(": ")
                        .append(value == null ? "" : value.replace("\r", "").replace("\n", ""))
                        .append("\r\n");
            }
        }
        if (length >= 0) {
            head.append("Content-Length: ").append(length).append("\r\n");
        }
        head.append("\r\n");
        socket.getOutputStream().write(head.toString().getBytes(StandardCharsets.ISO_8859_1));
        requestHeadWritten = true;
    }

    private String hostHeader() {
        URL url = getURL();
        String host = url.getHost();
        String h = host.indexOf(':') >= 0 ? "[" + host + "]" : host;
        boolean https = "https".equalsIgnoreCase(url.getProtocol());
        int port = url.getPort();
        boolean defaultPort = port <= 0 || (https && port == 443) || (!https && port == 80);
        return defaultPort ? h : h + ":" + port;
    }

    private Socket openSocket(String host, int port, boolean https) throws IOException {
        Socket result;
        if (https) {
            SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
            SSLSocket ssl = (SSLSocket) factory.createSocket();
            SSLParameters parameters = ssl.getSSLParameters();
            parameters.setEndpointIdentificationAlgorithm("HTTPS");
            if (!isIpLiteral(host)) {
                parameters.setServerNames(Collections.singletonList(new SNIHostName(host)));
            }
            ssl.setSSLParameters(parameters);
            ssl.connect(new InetSocketAddress(host, port), getConnectTimeout());
            ssl.startHandshake();
            result = ssl;
        } else {
            result = new Socket();
            result.connect(new InetSocketAddress(host, port), getConnectTimeout());
        }
        result.setSoTimeout(getReadTimeout());
        return result;
    }

    private static boolean isIpLiteral(String host) {
        return host.indexOf(':') >= 0 || host.matches("[0-9.]+");
    }

    private void parseStatus(String line) throws IOException {
        String[] parts = line.split(" ");
        if (parts.length < 2) {
            throw new IOException("invalid HTTP status line : " + line);
        }
        try {
            responseCode = Integer.parseInt(parts[1].trim());
        } catch (NumberFormatException ex) {
            throw new IOException("invalid HTTP status code : " + line);
        }
        responseMessage = parts.length > 2 ? line.substring(line.indexOf(parts[2])) : "";
    }

    private String firstHeader(String name) {
        if (name == null) {
            return null;
        }
        for (Map.Entry<String, List<String>> e : responseHeaders.entrySet()) {
            if (e.getKey() != null && e.getKey().equalsIgnoreCase(name)
                    && !e.getValue().isEmpty()) {
                return e.getValue().get(0);
            }
        }
        return null;
    }

    private static byte[] readChunked(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        while (true) {
            String sizeLine = readLine(in);
            if (sizeLine == null) {
                break;
            }
            String hex = sizeLine.trim();
            int semi = hex.indexOf(';');
            if (semi >= 0) {
                hex = hex.substring(0, semi);
            }
            int size;
            try {
                size = Integer.parseInt(hex, 16);
            } catch (NumberFormatException ex) {
                throw new IOException("invalid chunk size : " + sizeLine);
            }
            if (size == 0) {
                String trailer;
                while ((trailer = readLine(in)) != null && !trailer.isEmpty()) {
                    // ignore trailers
                }
                break;
            }
            out.write(readExactly(in, size));
            readLine(in);
        }
        return out.toByteArray();
    }

    private static byte[] readExactly(InputStream in, int length) throws IOException {
        byte[] buffer = new byte[length];
        int offset = 0;
        while (offset < length) {
            int read = in.read(buffer, offset, length - offset);
            if (read < 0) {
                break;
            }
            offset += read;
        }
        if (offset == length) {
            return buffer;
        }
        byte[] shorter = new byte[offset];
        System.arraycopy(buffer, 0, shorter, 0, offset);
        return shorter;
    }

    private static byte[] readToEnd(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) >= 0) {
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        int c;
        boolean any = false;
        while ((c = in.read()) >= 0) {
            any = true;
            if (c == '\n') {
                break;
            }
            if (c != '\r') {
                line.write(c);
            }
        }
        return any ? new String(line.toByteArray(), StandardCharsets.ISO_8859_1) : null;
    }

    private static long parseLong(String value, long fallback) {
        try {
            return Long.parseLong(value.trim());
        } catch (RuntimeException ex) {
            return fallback;
        }
    }

    private static void closeQuietly(java.io.Closeable closeable) {
        if (closeable != null) {
            try {
                closeable.close();
            } catch (IOException ignore) {
                // nothing to do
            }
        }
    }
}
