package Jni;

import android.media.MediaExtractor;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import java.io.File;
import java.util.Arrays;
import VideoHandle.EpEditor;
import VideoHandle.EpVideo;
import static Jni.MediaTestSupport.rms;
import static org.junit.Assert.*;

/**
 * OPPO 真机复现问题的设备回归测试，覆盖初始音频延迟、剪辑延迟与多声道保留。
 */
public class AudioMergeRegressionTest {
    private MediaTestSupport media;
    /**
     * 释放用例临时媒体，避免后续执行读取到旧结果。
     */
    @Before public void setUp() throws Exception { media = new MediaTestSupport(); }
    @After public void tearDown() { if (media != null) media.close(); }

    /**
     * 先核实输入确有延迟，再检查合并结果起始静音区与延迟后的可听内容。
     */
    @Test public void preservesInitialAudioDelay() throws Exception {
        File delayed = delayedVideo();
        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(delayed.getPath());
            extractor.selectTrack(TrackUtils.selectAudioTrack(extractor));
            assertTrue("Fixture must have delayed audio", extractor.getSampleTime() > 200000);
        } finally { extractor.release(); }
        assertTrue(rms(media.decodeAudio(delayed), 0.05, 0.15) < 2);
        File second = media.video("second.mp4", 0.5, 0.5);
        short[] merged = media.decodeAudio(merge("delay.mp4", new EpVideo(delayed.getPath()), new EpVideo(second.getPath())));
        assertTrue("Initial delay must remain silent", rms(merged, 0.05, 0.15) < 2);
        assertTrue("Delayed audio must remain audible", rms(merged, 0.4, 0.6) > 100);
    }

    /**
     * 检查后续片段和剪辑后片段的延迟，防止修复仅对第一个完整输入生效。
     */
    @Test public void preservesDelayInLaterAndClippedSegments() throws Exception {
        File delayed = delayedVideo();
        File normal = media.video("normal.mp4", 0.5, 0.5);
        short[] later = media.decodeAudio(merge("later.mp4", new EpVideo(normal.getPath()), new EpVideo(delayed.getPath())));
        assertTrue(rms(later, 0.65, 0.75) < 2);
        assertTrue(rms(later, 0.95, 1.15) > 100);
        short[] clipped = media.decodeAudio(merge("clipped-delay.mp4",
                new EpVideo(delayed.getPath()).clip(0.1f, 0.6f), new EpVideo(normal.getPath())));
        assertTrue(rms(clipped, 0.03, 0.12) < 2);
        assertTrue(rms(clipped, 0.3, 0.45) > 100);
    }

    /**
     * 两个布局兼容的六声道输入合并后仍应保留六声道。
     */
    @Test public void retainsMatchingSixChannelInputs() throws Exception {
        File surround = surroundVideo();
        assertEquals(6, VideoUitls.getChannelCount(surround.getPath()));
        File output = merge("surround-merged.mp4", new EpVideo(surround.getPath()), new EpVideo(surround.getPath()));
        assertEquals(6, VideoUitls.getChannelCount(output.getPath()));
    }

    /**
     * 混合静音、六声道和双声道输入，确认输出不降混且各有声区间仍有内容。
     */
    @Test public void silentAndStereoInputsDoNotDownmixSurround() throws Exception {
        File surround = surroundVideo();
        File stereo = media.file("stereo.mp4");
        assertTrue(media.run("ffmpeg", "-y", "-i", surround.getPath(), "-c:v", "copy",
                "-ac", "2", "-c:a", "aac", stereo.getPath()));
        assertEquals(2, VideoUitls.getChannelCount(stereo.getPath()));
        File silent = media.video("silent.mp4", 0.5, -1);
        File output = merge("mixed-surround.mp4", new EpVideo(silent.getPath()),
                new EpVideo(surround.getPath()), new EpVideo(stereo.getPath()));
        assertEquals(6, VideoUitls.getChannelCount(output.getPath()));
        short[] samples = media.decodeAudio(output);
        assertTrue(rms(samples, 0.1, 0.4) < 2);
        assertTrue(rms(samples, 0.7, 0.9) > 100);
        assertTrue(rms(samples, 1.2, 1.4) > 100);
    }

    /**
     * 生成音轨延后 0.3 秒开始的视频，作为验证起始静音是否保留的基准。
     */
    private File delayedVideo() throws Exception {
        File output = media.file("delayed.mp4");
        assertTrue(media.run("ffmpeg", "-y", "-loop", "1", "-framerate", "25", "-i", media.image().getPath(),
                "-itsoffset", "0.3", "-i", media.wave("delayed.wav", 0.5, 440).getPath(), "-t", "0.9",
                "-c:v", "mpeg4", "-pix_fmt", "yuv420p", "-c:a", "aac", output.getPath()));
        return output;
    }

    /**
     * 生成明确包含六声道 AAC 的短视频，避免把单声道样本误当成多声道测试。
     */
    private File surroundVideo() throws Exception {
        File output = media.file("surround.mp4");
        assertTrue(media.run("ffmpeg", "-y", "-loop", "1", "-framerate", "25", "-i", media.image().getPath(),
                "-i", media.wave("surround.wav", 0.5, 440).getPath(), "-t", "0.5", "-c:v", "mpeg4",
                "-pix_fmt", "yuv420p", "-ac", "6", "-c:a", "aac", output.getPath()));
        return output;
    }

    /**
     * 提交指定顺序的视频配置并等待真实合并成功，再返回结果供解码断言。
     */
    private File merge(String name, EpVideo... videos) throws Exception {
        File output = media.file(name);
        MediaTestSupport.Completion done = new MediaTestSupport.Completion();
        EpEditor.merge(Arrays.asList(videos), new EpEditor.OutputOption(output.getPath()), done);
        assertTrue("Merge failed: " + name, done.await());
        return output;
    }
}
