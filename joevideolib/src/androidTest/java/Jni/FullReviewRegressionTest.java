package Jni;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.util.Arrays;
import java.util.Locale;
import VideoHandle.EpDraw;
import VideoHandle.EpEditor;
import VideoHandle.EpVideo;
import static Jni.MediaTestSupport.rms;
import static org.junit.Assert.*;

/** 全量评审边界：共同时间原点、图片序列完整性、独立宽高比与可选原生依赖。 */
public class FullReviewRegressionTest {
    private MediaTestSupport media;

    @Before public void setUp() throws Exception { media = new MediaTestSupport(); }
    @After public void tearDown() { if (media != null) media.close(); }

    /** 视频晚于音轨开始时，首画面与尾部音频都必须保留原有位置。 */
    @Test public void lateVideoUsesCommonTimelineWithoutCuttingAudioTail() throws Exception {
        File first = lateVideo();
        long start = videoStart(first);
        assertTrue("Fixture video must start late", start > 250000);
        double sourceEnergy = rms(media.decodeAudio(first), start / 1000000.0 + 0.05,
                start / 1000000.0 + 0.15);
        assertTrue(sourceEnergy > 100);
        File second = media.video("second.mp4", 0.5, 0.5);
        File output = merge("common.mp4", new EpEditor.OutputOption(media.file("common.mp4").getPath()),
                new EpVideo(first.getPath()), new EpVideo(second.getPath()));
        long outputStart = videoStart(output);
        assertEquals("Encoder must not duplicate frames before the first picture", start, outputStart, 40000);
        short[] samples = media.decodeAudio(output);
        assertTrue(rms(samples, outputStart / 1000000.0 + 0.05, outputStart / 1000000.0 + 0.15) > 100);
        assertTrue("Leading gap must be included when trimming the audio tail", rms(samples, 0.7, 0.8) > 100);
        assertEquals(1440000L, FFmpegCmd.getVideoTimelineDuration(output.getPath()), 100000);
    }

    /** 指定输出帧率和剪辑时，也不能令后段音轨提前或重新补齐首帧之前的画面。 */
    @Test public void commonTimelineSurvivesClipAndExplicitFrameRate() throws Exception {
        File late = lateVideo();
        File normal = media.video("normal.mp4", 0.5, 0.5);
        EpEditor.OutputOption option = new EpEditor.OutputOption(media.file("rate.mp4").getPath());
        option.frameRate = 30;
        File output = merge("rate.mp4", option, new EpVideo(normal.getPath()),
                new EpVideo(late.getPath()).clip(0.1f, 0.7f));
        short[] samples = media.decodeAudio(output);
        assertTrue(rms(samples, 0.55, 0.65) < 2);
        assertTrue(rms(samples, 0.9, 1.1) > 100);
    }

    /** 整个文件的时间戳平移不应被误算成片段内容时长。 */
    @Test public void commonTimestampOffsetDoesNotCreateFrozenGap() throws Exception {
        File shifted = media.file("shifted.mp4");
        assertTrue(media.run("ffmpeg", "-y", "-loop", "1", "-framerate", "25", "-i", media.image().getPath(),
                "-i", media.wave("tone.wav", 0.5, 440).getPath(), "-t", "0.5", "-c:v", "mpeg4",
                "-pix_fmt", "yuv420p", "-c:a", "aac", "-output_ts_offset", "2", shifted.getPath()));
        File other = media.video("other.mp4", 0.5, 0.5);
        EpEditor.OutputOption option = new EpEditor.OutputOption(media.file("offset.mp4").getPath());
        File output = merge("offset.mp4", option, new EpVideo(shifted.getPath()), new EpVideo(other.getPath()));
        assertEquals(1040000L, FFmpegCmd.getVideoTimelineDuration(output.getPath()), 150000);
    }

    /** 输入节奏和输出帧率一致时，每张图片均应成为一帧，包括非整数帧率。 */
    @Test public void pictureSequencePreservesAllFramesAtRequestedRates() throws Exception {
        for (int i = 1; i <= 10; i++) {
            Bitmap image = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888);
            image.eraseColor(0xff000000 | (i * 20 << 16));
            try (FileOutputStream stream = new FileOutputStream(media.file(String.format(Locale.US, "img%03d.png", i)))) {
                assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, stream));
            } finally { image.recycle(); }
        }
        for (float rate : new float[]{10, 30, 2.5f}) {
            File output = media.file("pictures-" + rate + ".mp4");
            MediaTestSupport.Completion done = new MediaTestSupport.Completion();
            EpEditor.pic2video(media.file("img%03d.png").getPath(), output.getPath(), 64, 64, rate, done);
            assertTrue(done.await());
            MediaExtractor extractor = new MediaExtractor();
            try {
                extractor.setDataSource(output.getPath());
                int video = TrackUtils.selectVideoTrack(extractor);
                long duration = extractor.getTrackFormat(video).getLong(MediaFormat.KEY_DURATION);
                extractor.selectTrack(video);
                int frames = 0;
                while (extractor.getSampleTime() >= 0) { frames++; if (!extractor.advance()) break; }
                assertEquals("Dropped pictures at " + rate, 10, frames);
                assertEquals((long) (10000000.0 / rate), duration, 50000);
            } finally { extractor.release(); }
        }
    }

    /** 未缩放时，单独设置宽高比仍应对裸视频、已有滤镜和图片叠加三条路径生效。 */
    @Test public void displayAspectWorksIndependentlyOfResize() throws Exception {
        File input = media.video("input.mp4", 0.5, -1);
        for (int mode = 0; mode < 3; mode++) {
            EpVideo video = new EpVideo(input.getPath());
            if (mode == 1) video.addFilter("hflip");
            if (mode == 2) video.addDraw(new EpDraw(media.image().getPath(), 0, 0, 16, 16, false));
            File output = media.file("aspect-" + mode + ".mp4");
            EpEditor.OutputOption option = new EpEditor.OutputOption(output.getPath());
            option.setSar(4);
            MediaTestSupport.Completion done = new MediaTestSupport.Completion();
            EpEditor.exec(video, option, done);
            assertTrue(done.await());
            File rendered = media.file("aspect-" + mode + ".png");
            assertTrue(media.run("ffmpeg", "-y", "-i", output.getPath(), "-vf", "scale=iw*sar:ih",
                    "-frames:v", "1", rendered.getPath()));
            Bitmap image = BitmapFactory.decodeFile(rendered.getPath());
            try { assertEquals(9.0 / 16, image.getWidth() / (double) image.getHeight(), 0.02); }
            finally { image.recycle(); }
        }
    }

    /** 默认包安全暴露不可用状态，不再在类加载阶段抛出缺少可选库的异常。 */
    @Test @SuppressWarnings("deprecation")
    public void legacyColorExtensionIsExplicitlyOptional() throws Exception {
        assertNotNull(Class.forName("Jni.ColorUtils"));
        assertFalse(ColorUtils.isAvailable());
    }

    /** 探测失败必须关闭原生输入并释放队列，后续有效合并仍能执行。 */
    @Test public void nativeProbeFailureDoesNotPoisonFollowingTask() throws Exception {
        try {
            FFmpegCmd.getVideoTimelineDuration(media.file("missing.mp4").getPath());
            fail("Missing input must fail probing");
        } catch (IllegalArgumentException expected) { }
        File audioOnly = media.wave("audio-only.wav", 0.5, 440);
        File video = media.video("valid.mp4", 0.5, 0.5);
        MediaTestSupport.Completion failed = new MediaTestSupport.Completion();
        EpEditor.merge(Arrays.asList(new EpVideo(audioOnly.getPath()), new EpVideo(video.getPath())),
                new EpEditor.OutputOption(media.file("invalid.mp4").getPath()), failed);
        assertFalse(failed.await());
        EpEditor.OutputOption valid = new EpEditor.OutputOption(media.file("following.mp4").getPath());
        File output = merge("following.mp4", valid, new EpVideo(video.getPath()), new EpVideo(video.getPath()));
        assertTrue(FFmpegCmd.getVideoTimelineDuration(output.getPath()) > 0);
    }

    /** 构造视频首帧较晚、但声音与首画面对齐的输入，区分轨道起点和内容起点。 */
    private File lateVideo() throws Exception {
        File audio = media.wave("aligned.wav", 0.9, 440);
        try (RandomAccessFile data = new RandomAccessFile(audio, "rw")) {
            data.seek(44);
            data.write(new byte[(int) (44100 * 0.3) * 2]);
        }
        File video = media.file("late.mp4");
        assertTrue(media.run("ffmpeg", "-y", "-itsoffset", "0.3", "-loop", "1", "-framerate", "25",
                "-i", media.image().getPath(), "-i", audio.getPath(), "-t", "0.9", "-vsync", "0",
                "-c:v", "mpeg4", "-pix_fmt", "yuv420p", "-c:a", "aac", video.getPath()));
        return video;
    }

    /** 返回首个视频样本的展示时间，单位微秒。 */
    private static long videoStart(File video) throws Exception {
        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(video.getPath());
            extractor.selectTrack(TrackUtils.selectVideoTrack(extractor));
            return extractor.getSampleTime();
        } finally { extractor.release(); }
    }

    /** 等待真实任务终态，测试线程不通过 sleep 猜测原生完成时间。 */
    private File merge(String name, EpEditor.OutputOption option, EpVideo... videos) throws Exception {
        MediaTestSupport.Completion done = new MediaTestSupport.Completion();
        EpEditor.merge(Arrays.asList(videos), option, done);
        assertTrue("Merge failed: " + name, done.await());
        return media.file(name);
    }
}
