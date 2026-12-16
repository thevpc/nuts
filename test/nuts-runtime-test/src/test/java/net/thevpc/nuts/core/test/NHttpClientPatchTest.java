package net.thevpc.nuts.core.test;

import net.thevpc.nuts.Nuts;
import net.thevpc.nuts.net.NHttpClient;
import net.thevpc.nuts.net.NHttpResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PATCH used to rely on reflective access to {@code HttpURLConnection.method}, which modular JDKs
 * refuse; the raw connection must send it and read the response like any other method.
 */
public class NHttpClientPatchTest {

    private Server server;

    @BeforeAll
    static void init() {
        Nuts.require();
    }

    @AfterEach
    void stop() throws IOException {
        if (server != null) {
            server.close();
        }
    }

    @Test
    public void patchIsSentWithHeadersAndBody() throws Exception {
        server = new Server();
        byte[] body = "[{\"op\":\"add\",\"path\":\"/fields/System.Title\",\"value\":\"x\"}]"
                .getBytes(StandardCharsets.UTF_8);

        NHttpResponse response = NHttpClient.of()
                .PATCH(server.url("/items/1"))
                .header("Content-Type", "application/json-patch+json")
                .header("Authorization", "Basic abc")
                .requestBody(body)
                .run();

        assertEquals(200, response.intStatusCode());
        assertEquals("PATCH", server.lastMethod);
        assertEquals("/items/1", server.lastPath);
        assertEquals("Basic abc", server.lastHeaders.get("authorization"));
        assertEquals("application/json-patch+json", server.lastHeaders.get("content-type"));
        assertEquals(new String(body, StandardCharsets.UTF_8),
                new String(server.lastBody, StandardCharsets.UTF_8));
        assertTrue(response.contentAsString().contains("\"ok\":true"), response.contentAsString());
    }

    @Test
    public void chunkedResponsesAreDecoded() throws Exception {
        server = new Server();

        NHttpResponse response = NHttpClient.of()
                .PATCH(server.url("/chunked"))
                .requestBody("{}".getBytes(StandardCharsets.UTF_8))
                .run();

        assertEquals(200, response.intStatusCode());
        assertEquals("{\"chunked\":true}", response.contentAsString());
    }

    @Test
    public void errorBodiesAreAvailable() throws Exception {
        server = new Server();

        NHttpResponse response = NHttpClient.of()
                .PATCH(server.url("/error"))
                .requestBody("{}".getBytes(StandardCharsets.UTF_8))
                .run();

        assertEquals(400, response.intStatusCode());
        assertTrue(response.contentAsString().contains("bad field"), response.contentAsString());
    }

    // --------------------------------------------------------------- fixture

    private static final class Server implements Closeable {

        private final ServerSocket socket;
        private final Thread thread;
        private final AtomicBoolean running = new AtomicBoolean(true);
        volatile String lastMethod;
        volatile String lastPath;
        volatile Map<String, String> lastHeaders;
        volatile byte[] lastBody;

        Server() throws IOException {
            socket = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
            thread = new Thread(this::loop, "nhttp-patch-server");
            thread.setDaemon(true);
            thread.start();
        }

        String url(String path) {
            return "http://127.0.0.1:" + socket.getLocalPort() + path;
        }

        private void loop() {
            while (running.get()) {
                try (Socket client = socket.accept()) {
                    handle(client);
                } catch (IOException ex) {
                    if (running.get()) {
                        // tests fail on their own assertions
                    }
                }
            }
        }

        private void handle(Socket client) throws IOException {
            InputStream in = new BufferedInputStream(client.getInputStream());
            OutputStream out = client.getOutputStream();
            String requestLine = readLine(in);
            if (requestLine == null) {
                return;
            }
            String[] parts = requestLine.split(" ");
            lastMethod = parts[0];
            lastPath = parts[1];
            Map<String, String> headers = new LinkedHashMap<>();
            String line;
            while ((line = readLine(in)) != null && !line.isEmpty()) {
                int colon = line.indexOf(':');
                if (colon > 0) {
                    headers.put(line.substring(0, colon).trim().toLowerCase(Locale.ROOT),
                            line.substring(colon + 1).trim());
                }
            }
            lastHeaders = headers;
            int length = headers.containsKey("content-length")
                    ? Integer.parseInt(headers.get("content-length")) : 0;
            lastBody = readExactly(in, length);

            if ("/chunked".equals(lastPath)) {
                writeChunked(out, "{\"chunked\":true}");
            } else if ("/error".equals(lastPath)) {
                byte[] payload = "{\"message\":\"bad field\"}".getBytes(StandardCharsets.UTF_8);
                write(out, "HTTP/1.1 400 Bad Request\r\nContent-Type: application/json\r\n"
                        + "Content-Length: " + payload.length + "\r\nConnection: close\r\n\r\n");
                out.write(payload);
            } else {
                byte[] payload = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
                write(out, "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n"
                        + "Content-Length: " + payload.length + "\r\nConnection: close\r\n\r\n");
                out.write(payload);
            }
            out.flush();
        }

        private static void writeChunked(OutputStream out, String body) throws IOException {
            byte[] all = body.getBytes(StandardCharsets.UTF_8);
            write(out, "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n"
                    + "Transfer-Encoding: chunked\r\nConnection: close\r\n\r\n");
            int half = all.length / 2;
            writeChunk(out, all, 0, half);
            writeChunk(out, all, half, all.length - half);
            write(out, "0\r\n\r\n");
        }

        private static void writeChunk(OutputStream out, byte[] data, int offset, int length)
                throws IOException {
            write(out, Integer.toHexString(length) + "\r\n");
            out.write(data, offset, length);
            write(out, "\r\n");
        }

        private static void write(OutputStream out, String text) throws IOException {
            out.write(text.getBytes(StandardCharsets.ISO_8859_1));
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
            return buffer;
        }

        @Override
        public void close() throws IOException {
            running.set(false);
            socket.close();
        }
    }
}
