package Jni;

import android.system.Os;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import java.io.File;
import java.util.Arrays;
import VideoHandle.EpEditor;
import VideoHandle.EpVideo;
import static Jni.MediaTestSupport.rms;
import static Jni.MediaTestSupport.trackDurations;
import static org.junit.Assert.*;

/**
 * 第二轮评审问题的设备回归测试，检查输出轨道和实际 PCM 内容，不仅检查文件是否生成。
 */
public class MediaRegressionTest {
    private MediaTestSupport media;
    /**
     * 清理当前用例生成的媒体文件与目录。
     */
    @Before public void setUp() throws Exception { media = new MediaTestSupport(); }
    @After public void tearDown() { if (media != null) media.close(); }

    /**
     * 交替使用 -n 和 -y，确认成功或失败任务都不会将覆盖选项污染到下一项。
     */
    @Test public void overwriteFlagsResetAfterSuccessAndFailure() throws Exception {
        File input = media.wave("input.wav", 0.5, 440);
        File output = media.file("output.wav");
        for (int i = 0; i < 3; i++) {
            output.delete();
            assertTrue(convert("-n", input, output));
            assertTrue(convert("-y", input, output));
            assertFalse("-n must still reject an existing output", convert("-n", input, output));
            assertTrue("Rejected task must not poison next task", convert("-y", input, output));
        }
    }

    /**
     * 先执行静音编码再复制音频流，确认 -vol 不会遗留并改变后续任务。
     */
    @Test public void audioVolumeOptionDoesNotLeakIntoFollowingStreamCopy() throws Exception {
        File input = media.wave("input.wav", 0.5, 440);
        assertTrue(media.run("ffmpeg", "-y", "-i", input.getPath(), "-vol", "0", "-c:a", "pcm_s16le",
                media.file("muted.wav").getPath()));
        File copied = media.file("copied.wav");
        assertTrue(media.run("ffmpeg", "-y", "-i", input.getPath(), "-c:a", "copy", copied.getPath()));
        assertTrue("Following task must retain its original volume", rms(media.decodeAudio(copied), 0.1, 0.4) > 100);
    }

    /**
     * 检查任务完成时报告已刷新，后续任务不再写入旧报告，并恢复测试前的环境变量。
     */
    @Test public void reportFileIsFinishedBeforeTheNextTask() throws Exception {
        File input = media.wave("input.wav", 0.5, 440);
        File report = media.file("report.log");
        String previous = System.getenv("FFREPORT");
        try {
            Os.setenv("FFREPORT", "file=" + report.getPath() + ":level=32", true);
            assertTrue(convert("-y", input, media.file("reported.wav")));
            assertTrue("Report must be flushed at completion", report.length() > 0);
            long completedSize = report.length();
            Os.unsetenv("FFREPORT");
            assertTrue(convert("-y", input, media.file("following.wav")));
            assertEquals("Following task must not write to the prior report", completedSize, report.length());
        } finally {
            if (previous == null) Os.unsetenv("FFREPORT");
            else Os.setenv("FFREPORT", previous, true);
        }
    }

    /**
     * 通过采样区间检查短音轨结束后的静音，以及下一视频片段的声音位置。
     */
    @Test public void shortAudioIsPaddedBeforeNextVideoSegment() throws Exception {
        File first = media.video("long.mp4", 1.5, 0.5);
        File second = media.video("second.mp4", 0.5, 0.5);
        File merged = merge("sync.mp4", new EpVideo(first.getPath()), new EpVideo(second.getPath()));
        assertAligned(merged);
        short[] samples = media.decodeAudio(merged);
        assertTrue("First segment must remain silent after its audio ends", rms(samples, 0.8, 1.2) < 2);
        assertTrue("Next segment must retain its audio at its own position", rms(samples, 1.7, 1.9) > 100);
    }

    /**
     * 剪辑后按新的视频长度补齐音轨，避免仍按原视频长度填充静音。
     */
    @Test public void clippedSegmentUsesClippedDurationForPadding() throws Exception {
        File first = media.video("long.mp4", 1.5, 0.5);
        File second = media.video("second.mp4", 0.5, 0.5);
        File merged = merge("clipped.mp4", new EpVideo(first.getPath()).clip(0.25f, 1), new EpVideo(second.getPath()));
        assertAligned(merged);
        assertEquals(1500000L, trackDurations(merged)[0], 100000);
        short[] samples = media.decodeAudio(merged);
        assertTrue(rms(samples, 0.6, 0.85) < 2);
        assertTrue(rms(samples, 1.2, 1.4) > 100);
    }

    /**
     * 交换有声和静音片段顺序，检查有声内容保留且静音区没有串音。
     */
    @Test public void silentSegmentsRetainVoicedSegmentsInEitherOrder() throws Exception {
        File voiced = media.video("voiced.mp4", 0.5, 0.5);
        File silent = media.video("silent.mp4", 0.5, -1);
        File after = merge("silent-after.mp4", new EpVideo(voiced.getPath()), new EpVideo(silent.getPath()));
        assertAligned(after);
        short[] samples = media.decodeAudio(after);
        assertTrue(rms(samples, 0.1, 0.4) > 100);
        assertTrue(rms(samples, 0.7, 0.9) < 2);
        File before = merge("silent-before.mp4", new EpVideo(silent.getPath()), new EpVideo(voiced.getPath()));
        assertAligned(before);
        samples = media.decodeAudio(before);
        assertTrue(rms(samples, 0.1, 0.4) < 2);
        assertTrue(rms(samples, 0.7, 0.9) > 100);
    }

    /**
     * 全静音输入应输出有效视频，但不额外创建音轨。
     */
    @Test public void allSilentInputsRemainVideoOnly() throws Exception {
        File silent = media.video("silent.mp4", 0.5, -1);
        File merged = merge("silent-only.mp4", new EpVideo(silent.getPath()), new EpVideo(silent.getPath()));
        long[] durations = trackDurations(merged);
        assertTrue(durations[0] > 0);
        assertEquals(-1, durations[1]);
    }

    /**
     * 解码背景音乐结果，核对零音量与四分之一音量确实改变了样本能量。
     */
    @Test public void musicOnSilentVideoHonorsZeroAndQuarterVolume() throws Exception {
        File silent = media.video("silent.mp4", 0.5, -1);
        File audio = media.wave("music.wav", 0.5, 440);
        short[] muted = media.decodeAudio(music(silent, audio, "muted.mp4", 0));
        assertEquals(0, rms(muted, 0.1, 0.4), 1);
        double full = rms(media.decodeAudio(music(silent, audio, "full.mp4", 1)), 0.1, 0.4);
        double quarter = rms(media.decodeAudio(music(silent, audio, "quarter.mp4", 0.25f)), 0.1, 0.4);
        assertTrue("Baseline must be audible", full > 100);
        assertEquals("Requested volume must change actual decoded samples", 0.25, quarter / full, 0.05);
    }

    /**
     * 以指定覆盖策略执行 PCM 编码，返回真实原生任务的成功状态。
     */
    private boolean convert(String overwrite, File input, File output) throws Exception {
        return media.run("ffmpeg", overwrite, "-i", input.getPath(), "-c:a", "pcm_s16le", output.getPath());
    }

    /**
     * 提交合并并等待成功终态，返回供轨道或样本断言使用的输出文件。
     */
    private File merge(String name, EpVideo... videos) throws Exception {
        File output = media.file(name);
        MediaTestSupport.Completion completion = new MediaTestSupport.Completion();
        EpEditor.merge(Arrays.asList(videos), new EpEditor.OutputOption(output.getPath()), completion);
        assertTrue("Merge failed: " + name, completion.await());
        return output;
    }

    /**
     * 为静音视频添加指定音量的音乐，等待编码完成后返回输出路径。
     */
    private File music(File video, File audio, String name, float volume) throws Exception {
        File output = media.file(name);
        MediaTestSupport.Completion completion = new MediaTestSupport.Completion();
        EpEditor.music(video.getPath(), audio.getPath(), output.getPath(), 0, volume, completion);
        assertTrue("Music failed: " + name, completion.await());
        return output;
    }

    /**
     * 检查输出存在音轨，且音视频结束时长误差不超过 100ms，以容纳编码帧粒度。
     */
    private static void assertAligned(File output) throws Exception {
        long[] durations = trackDurations(output);
        assertTrue("Missing audio track", durations[1] > 0);
        assertEquals("Audio and video must end together", durations[0], durations[1], 100000);
    }
}
