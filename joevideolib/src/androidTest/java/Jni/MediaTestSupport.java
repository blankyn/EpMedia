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

/**
 * 设备回归测试的本地媒体辅助器；创建独立缓存目录、稳定样本，并等待真实 JNI 结果。
 * 由用例通过 close 统一删除自身文件，不访问宿主机或外部媒体服务。
 */
final class MediaTestSupport implements AutoCloseable {
    /**
     * 当前辅助器独占的临时目录，所有生成文件均位于其中。
     */
    private final File directory;

    /**
     * 在测试应用缓存内创建独占目录，避免不同用例的文件名和覆盖策略互相干扰。
     */
    MediaTestSupport() throws Exception {
        File cache = InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir();
        directory = File.createTempFile("media-regression-", "", cache);
        assertTrue(directory.delete());
        assertTrue(directory.mkdir());
    }

    /**
     * 构造当前目录下的路径对象，不在此创建或打开文件。
     */
    File file(String name) { return new File(directory, name); }

    /**
     * 生成指定秒数和频率的 44.1kHz、单声道、16 位小端 PCM 正弦波 WAV。
     */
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

    /**
     * 生成固定颜色的 64×64 PNG，写出后始终回收 Bitmap。
     */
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

    /**
     * 以本地图片和可选正弦波生成短视频，时长参数使用秒。
     * audioSeconds 小于 0 时不创建音轨，可用于验证静音输入；否则编码 AAC 音轨。
     */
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

    /**
     * 提交真实 FFmpeg argv 并有界等待终态；使用未知时长以避免依赖进度回调。
     */
    boolean run(String... commands) throws Exception {
        Completion completion = new Completion();
        FFmpegCmd.exec(commands, 0, completion);
        return completion.await();
    }

    /**
     * 将结果解码为 44.1kHz 单声道 PCM；先补齐起始时间戳对应的静音，保留声音位置。
     * 返回的小端短整型样本供时段能量断言使用，临时 raw 文件由本辅助器清理。
     */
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

    /**
     * 计算指定秒数区间内的均方根能量，并验证区间确实落在样本范围内。
     */
    static double rms(short[] samples, double start, double end) {
        int from = (int) (start * 44100);
        int to = (int) (end * 44100);
        assertTrue("Missing expected audio samples", to <= samples.length && to > from);
        double sum = 0;
        for (int i = from; i < to; i++) sum += (double) samples[i] * samples[i];
        return Math.sqrt(sum / (to - from));
    }

    /**
     * 读取视频和音轨时长，返回顺序为视频、音频，单位微秒；缺失轨道的位置为 -1。
     * 查询结束或异常时始终释放提取器。
     */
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

    /**
     * 递归删除本辅助器创建的全部媒体及根目录。
     */
    @Override public void close() { delete(directory); }

    /**
     * 先删除子项再删除目录；仅用于测试临时资源的尽力清理。
     */
    private static void delete(File file) {
        File[] children = file.listFiles();
        if (children != null) for (File child : children) delete(child);
        file.delete();
    }

    /**
     * 将异步终态转换为有界等待；门闩同时保证成功标记对等待线程可见。
     */
    static final class Completion implements OnEditorListener {
        /**
         * 仅终态释放的门闩，不依赖可能缺省的中间进度。
         */
        private final CountDownLatch done = new CountDownLatch(1);
        private boolean success;
        /**
         * 最多等待 30 秒取得真实终态，超时直接让用例失败；返回是否成功。
         */
        @Override public void onProgress(float progress) { }
        @Override public void onSuccess() { success = true; done.countDown(); }
        @Override public void onFailure() { done.countDown(); }
        boolean await() throws Exception {
            assertTrue("Timed out waiting for FFmpeg", done.await(30, TimeUnit.SECONDS));
            return success;
        }
    }
}
