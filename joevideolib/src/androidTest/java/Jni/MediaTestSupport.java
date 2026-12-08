package Jni;

import android.graphics.Bitmap;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import VideoHandle.OnEditorListener;
import static org.junit.Assert.*;

/** Deterministic, local media fixtures for the packaged native libraries. */
final class MediaTestSupport implements AutoCloseable {
    private final File directory;

    MediaTestSupport() throws Exception {
        File cache = InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir();
        directory = File.createTempFile("media-regression-", "", cache);
        assertTrue(directory.delete());
        assertTrue(directory.mkdir());
    }

    File file(String name) { return new File(directory, name); }

    File wave(String name, double seconds, int frequency) throws Exception {
        File file = file(name);
        int samples = (int) (44100 * seconds);
        ByteBuffer wave = ByteBuffer.allocate(44 + samples * 2).order(ByteOrder.LITTLE_ENDIAN);
        wave.put(new byte[]{'R','I','F','F'}).putInt(36 + samples * 2);
        wave.put(new byte[]{'W','A','V','E','f','m','t',' '}).putInt(16).putShort((short) 1)
                .putShort((short) 1).putInt(44100).putInt(88200).putShort((short) 2).putShort((short) 16);
        wave.put(new byte[]{'d','a','t','a'}).putInt(samples * 2);
        for (int i = 0; i < samples; i++) {
            wave.putShort((short) (Math.sin(i * 2 * Math.PI * frequency / 44100) * 1000));
        }
        try (FileOutputStream stream = new FileOutputStream(file)) { stream.write(wave.array()); }
        return file;
    }

    File image() throws Exception {
        File file = file("frame.png");
        Bitmap image = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888);
        try {
            image.eraseColor(0xff336699);
            try (FileOutputStream stream = new FileOutputStream(file)) {
                assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, stream));
            }
        } finally {
            image.recycle();
        }
        return file;
    }

    /** Negative audioSeconds creates a video with no audio track. */
    File video(String name, double videoSeconds, double audioSeconds) throws Exception {
        File output = file(name);
        List<String> commands = new ArrayList<>(Arrays.asList("ffmpeg", "-y", "-loop", "1",
                "-framerate", "25", "-i", image().getPath()));
        if (audioSeconds >= 0) {
            commands.addAll(Arrays.asList("-i", wave(name + ".wav", audioSeconds, 440).getPath()));
        }
        commands.addAll(Arrays.asList("-t", Double.toString(videoSeconds), "-c:v", "mpeg4",
                "-pix_fmt", "yuv420p"));
        if (audioSeconds >= 0) commands.addAll(Arrays.asList("-c:a", "aac"));
        else commands.add("-an");
        commands.add(output.getPath());
        assertTrue("Unable to create " + name, run(commands.toArray(new String[0])));
        return output;
    }

    boolean run(String... commands) throws Exception {
        Completion completion = new Completion();
        FFmpegCmd.exec(commands, 0, completion);
        return completion.await();
    }

    short[] decodeAudio(File input) throws Exception {
        File raw = file("decoded.raw");
        assertTrue("Unable to decode " + input, run("ffmpeg", "-y", "-i", input.getPath(), "-vn",
                "-af", "aresample=async=1:first_pts=0", "-ac", "1", "-ar", "44100",
                "-c:a", "pcm_s16le", "-f", "s16le", raw.getPath()));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (FileInputStream stream = new FileInputStream(raw)) {
            byte[] buffer = new byte[4096];
            int length;
            while ((length = stream.read(buffer)) != -1) bytes.write(buffer, 0, length);
        }
        ByteBuffer pcm = ByteBuffer.wrap(bytes.toByteArray()).order(ByteOrder.LITTLE_ENDIAN);
        short[] samples = new short[pcm.remaining() / 2];
        for (int i = 0; i < samples.length; i++) samples[i] = pcm.getShort();
        return samples;
    }

    static double rms(short[] samples, double start, double end) {
        int from = (int) (start * 44100);
        int to = (int) (end * 44100);
        assertTrue("Missing expected audio samples", to <= samples.length && to > from);
        double sum = 0;
        for (int i = from; i < to; i++) sum += (double) samples[i] * samples[i];
        return Math.sqrt(sum / (to - from));
    }

    /** Returns video/audio durations, or -1 for a missing track. */
    static long[] trackDurations(File input) throws Exception {
        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(input.getPath());
            int video = TrackUtils.selectVideoTrack(extractor);
            int audio = TrackUtils.selectAudioTrack(extractor);
            return new long[]{video < 0 ? -1 : extractor.getTrackFormat(video).getLong(MediaFormat.KEY_DURATION),
                    audio < 0 ? -1 : extractor.getTrackFormat(audio).getLong(MediaFormat.KEY_DURATION)};
        } finally {
            extractor.release();
        }
    }

    @Override public void close() { delete(directory); }

    private static void delete(File file) {
        File[] children = file.listFiles();
        if (children != null) for (File child : children) delete(child);
        file.delete();
    }

    static final class Completion implements OnEditorListener {
        private final CountDownLatch done = new CountDownLatch(1);
        private boolean success;
        @Override public void onProgress(float progress) { }
        @Override public void onSuccess() { success = true; done.countDown(); }
        @Override public void onFailure() { done.countDown(); }
        boolean await() throws Exception {
            assertTrue("Timed out waiting for FFmpeg", done.await(30, TimeUnit.SECONDS));
            return success;
        }
    }
}
