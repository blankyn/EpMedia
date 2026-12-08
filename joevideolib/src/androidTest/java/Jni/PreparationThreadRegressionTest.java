package Jni;

import android.os.StrictMode;
import android.os.SystemClock;
import android.os.strictmode.Violation;
import androidx.test.filters.SdkSuppress;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import VideoHandle.EpEditor;
import VideoHandle.EpVideo;
import static org.junit.Assert.*;

public class PreparationThreadRegressionTest {
    @Test public void slowNetworkMetadataDoesNotBlockMainThread() throws Exception {
        try (MediaTestSupport media = new MediaTestSupport();
             SlowMediaServer server = new SlowMediaServer(media.wave("input.wav", 0.5, 440))) {
            MediaTestSupport.Completion done = new MediaTestSupport.Completion();
            AtomicLong elapsed = new AtomicLong();
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                long start = SystemClock.elapsedRealtime();
                EpEditor.demuxer(server.url(), media.file("output.mp3").getPath(), EpEditor.Format.MP3, done);
                elapsed.set(SystemClock.elapsedRealtime() - start);
            });
            try {
                assertTrue("UI submission waited for network metadata: " + elapsed.get() + "ms", elapsed.get() < 500);
                assertTrue("Backend must actually request the URL", server.request.await(5, TimeUnit.SECONDS));
            } finally { server.respond.countDown(); }
            assertTrue("Background network preparation and encoding must succeed", done.await());
        }
    }

    @Test @SdkSuppress(minSdkVersion = 28)
    public void concatPreparationDoesNotReadOrWriteFilesOnMainThread() throws Exception {
        try (MediaTestSupport media = new MediaTestSupport()) {
            File first = media.wave("first.wav", 0.5, 440);
            File second = media.wave("second.wav", 0.5, 880);
            List<Violation> violations = Collections.synchronizedList(new ArrayList<>());
            MediaTestSupport.Completion done = new MediaTestSupport.Completion();
            Class.forName("Jni.FFmpegCmd");
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                StrictMode.ThreadPolicy previous = StrictMode.getThreadPolicy();
                StrictMode.setThreadPolicy(new StrictMode.ThreadPolicy.Builder()
                        .detectDiskReads().detectDiskWrites().penaltyListener(Runnable::run, violations::add).build());
                try {
                    EpEditor.mergeByLc(InstrumentationRegistry.getInstrumentation().getTargetContext(),
                            Arrays.asList(new EpVideo(first.getPath()), new EpVideo(second.getPath())),
                            new EpEditor.OutputOption(media.file("merged.wav").getPath()), done);
                } finally { StrictMode.setThreadPolicy(previous); }
            });
            assertTrue(done.await());
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> { });
            assertTrue("Preparation performed main-thread IO: " + violations, violations.isEmpty());
        }
    }

    /** Local fixture server: no host port mapping, external network, or fixed port required. */
    private static final class SlowMediaServer implements AutoCloseable {
        final CountDownLatch request = new CountDownLatch(1);
        final CountDownLatch respond = new CountDownLatch(1);
        private final ServerSocket server;
        private final Thread worker;
        private final byte[] data;

        SlowMediaServer(File wave) throws Exception {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (FileInputStream stream = new FileInputStream(wave)) {
                byte[] buffer = new byte[4096]; int count;
                while ((count = stream.read(buffer)) != -1) bytes.write(buffer, 0, count);
            }
            data = bytes.toByteArray();
            server = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
            worker = new Thread(() -> {
                while (!server.isClosed()) {
                    try (Socket socket = server.accept()) { serve(socket); }
                    catch (Exception error) { if (server.isClosed()) break; }
                }
            }, "media-regression-http");
            worker.setDaemon(true);
            worker.start();
        }

        String url() { return "http://127.0.0.1:" + server.getLocalPort() + "/input.wav"; }

        private void serve(Socket socket) throws Exception {
            socket.setSoTimeout(3000);
            BufferedReader reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
            String method = reader.readLine();
            if (method == null) return;
            int from = 0, to = data.length - 1;
            boolean range = false;
            String line;
            while ((line = reader.readLine()) != null && !line.isEmpty()) {
                if (line.toLowerCase(Locale.US).startsWith("range: bytes=")) {
                    String[] bounds = line.substring(line.indexOf('=') + 1).split("-", -1);
                    from = Integer.parseInt(bounds[0]);
                    if (!bounds[1].isEmpty()) to = Math.min(to, Integer.parseInt(bounds[1]));
                    range = true;
                }
            }
            request.countDown();
            // A buggy synchronous caller is delayed, rather than deadlocking the test.
            respond.await(2, TimeUnit.SECONDS);
            respond.countDown();
            if (from >= data.length || to < from) return;
            String headers = "HTTP/1.1 " + (range ? "206 Partial Content" : "200 OK") + "\r\n"
                    + "Content-Type: audio/wav\r\nAccept-Ranges: bytes\r\nConnection: close\r\n"
                    + "Content-Length: " + (to - from + 1) + "\r\n"
                    + (range ? "Content-Range: bytes " + from + "-" + to + "/" + data.length + "\r\n" : "") + "\r\n";
            OutputStream output = socket.getOutputStream();
            output.write(headers.getBytes(StandardCharsets.US_ASCII));
            if (!method.startsWith("HEAD ")) output.write(data, from, to - from + 1);
            output.flush();
        }

        @Override public void close() throws Exception {
            respond.countDown();
            server.close();
            worker.join(3000);
        }
    }
}
