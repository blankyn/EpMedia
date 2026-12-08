package Jni;

import android.content.Context;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import VideoHandle.OnEditorListener;
import VideoHandle.EpEditor;
import VideoHandle.EpVideo;
import static org.junit.Assert.*;

/**
 * 使用实际打包 JNI 库的设备测试，覆盖队列执行、失败后继续和特殊路径的无损拼接。
 */
public class FFmpegIntegrationTest {
    /**
     * 重复提交短音频转码并插入失败任务，验证真实 JNI 回调归属和回调链式提交。
     */
    @Test public void queuedTasksFailureAndCallbackChainingRunInPackagedLibrary() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File directory = new File(context.getCacheDir(), "ffmpeg-regression");
        assertTrue(directory.isDirectory() || directory.mkdirs());
        File input = new File(directory, "input.wav");
        writeWave(input);
        final int tasks = 30;
        CountDownLatch complete = new CountDownLatch(tasks + 2);
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger expectedFailures = new AtomicInteger();
        List<String> errors = Collections.synchronizedList(new ArrayList<String>());
        for (int i = 0; i < tasks; i++) {
            final int index = i;
            final File output = new File(directory, "output" + i + ".wav");
            FFmpegCmd.exec(command(input, output), 500000, new OnEditorListener() {
                @Override public void onProgress(float progress) {
                    if (Float.isNaN(progress) || Float.isInfinite(progress) || progress < 0 || progress > 1) {
                        errors.add("Invalid progress: " + progress);
                    }
                }
                @Override public void onSuccess() {
                    if (output.length() <= 44) errors.add("Empty output: " + output);
                    successes.incrementAndGet();
                    if (index == 0) {
                        FFmpegCmd.exec(command(input, new File(directory, "chained.wav")), 500000,
                                terminal(complete, successes, errors));
                    }
                    complete.countDown();
                }
                @Override public void onFailure() {
                    errors.add("Unexpected failure: " + index);
                    complete.countDown();
                }
            });
            if (i == 0) {
                FFmpegCmd.exec(command(new File(directory, "missing.wav"), new File(directory, "bad.wav")),
                        500000, new OnEditorListener() {
                            @Override public void onProgress(float progress) { }
                            @Override public void onSuccess() { errors.add("Missing input succeeded"); complete.countDown(); }
                            @Override public void onFailure() { expectedFailures.incrementAndGet(); complete.countDown(); }
                        });
            }
        }
        assertTrue("Timed out; errors=" + errors, complete.await(60, TimeUnit.SECONDS));
        assertEquals(errors.toString(), Collections.emptyList(), errors);
        assertEquals(tasks + 1, successes.get());
        assertEquals(1, expectedFailures.get());
        for (File file : directory.listFiles()) file.delete();
        directory.delete();
    }

    /**
     * 以真实带空格、单引号和中文的文件名拼接，验证清单转义能够被原生解析。
     */
    @Test public void concatAcceptsSpacesApostrophesAndUnicodeInRealFilenames() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File directory = new File(context.getCacheDir(), "concat-regression");
        assertTrue(directory.isDirectory() || directory.mkdirs());
        File first = new File(directory, "a b.wav");
        File second = new File(directory, "中文'c.wav");
        File output = new File(directory, "merged.wav");
        writeWave(first);
        writeWave(second);
        CountDownLatch complete = new CountDownLatch(1);
        AtomicInteger successes = new AtomicInteger();
        List<String> errors = Collections.synchronizedList(new ArrayList<String>());
        EpEditor.mergeByLc(context, java.util.Arrays.asList(new EpVideo(first.getAbsolutePath()),
                new EpVideo(second.getAbsolutePath())), new EpEditor.OutputOption(output.getAbsolutePath()),
                terminal(complete, successes, errors));
        assertTrue(complete.await(30, TimeUnit.SECONDS));
        assertTrue(errors.toString(), errors.isEmpty());
        assertEquals(1, successes.get());
        assertTrue(output.length() > first.length());
        for (File file : directory.listFiles()) file.delete();
        directory.delete();
    }

    /**
     * 为真实 JNI 任务记录成功数或错误，并在任一终态释放等待者。
     */
    private static OnEditorListener terminal(CountDownLatch complete, AtomicInteger successes,
                                             List<String> errors) {
        return new OnEditorListener() {
            @Override public void onProgress(float progress) { }
            @Override public void onSuccess() { successes.incrementAndGet(); complete.countDown(); }
            @Override public void onFailure() { errors.add("Unexpected terminal failure"); complete.countDown(); }
        };
    }

    /**
     * 构造保留参数边界的短 WAV 转码命令，不经过字符串拆分。
     */
    private static String[] command(File input, File output) {
        return new String[]{"ffmpeg", "-y", "-i", input.getAbsolutePath(), "-c:a", "pcm_s16le", output.getAbsolutePath()};
    }

    /**
     * 写入 0.5 秒、44.1kHz、单声道 PCM WAV，作为无需外部文件的稳定音频输入。
     */
    private static void writeWave(File file) throws Exception {
        int samples = 22050;
        ByteBuffer wave = ByteBuffer.allocate(44 + samples * 2).order(ByteOrder.LITTLE_ENDIAN);
        wave.put(new byte[]{'R','I','F','F'}).putInt(36 + samples * 2);
        wave.put(new byte[]{'W','A','V','E','f','m','t',' '}).putInt(16).putShort((short) 1)
                .putShort((short) 1).putInt(44100).putInt(88200).putShort((short) 2).putShort((short) 16);
        wave.put(new byte[]{'d','a','t','a'}).putInt(samples * 2);
        for (int i = 0; i < samples; i++) wave.putShort((short) (Math.sin(i * 2 * Math.PI * 440 / 44100) * 1000));
        try (FileOutputStream stream = new FileOutputStream(file)) { stream.write(wave.array()); }
    }
}
