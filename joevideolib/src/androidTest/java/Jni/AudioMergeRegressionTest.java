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

/** OPPO review regressions: preserve timing and channel count, not just file creation. */
public class AudioMergeRegressionTest {
    private MediaTestSupport media;
    @Before public void setUp() throws Exception { media = new MediaTestSupport(); }
    @After public void tearDown() { if (media != null) media.close(); }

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

    @Test public void retainsMatchingSixChannelInputs() throws Exception {
        File surround = surroundVideo();
        assertEquals(6, VideoUitls.getChannelCount(surround.getPath()));
        File output = merge("surround-merged.mp4", new EpVideo(surround.getPath()), new EpVideo(surround.getPath()));
        assertEquals(6, VideoUitls.getChannelCount(output.getPath()));
    }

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

    private File delayedVideo() throws Exception {
        File output = media.file("delayed.mp4");
        assertTrue(media.run("ffmpeg", "-y", "-loop", "1", "-framerate", "25", "-i", media.image().getPath(),
                "-itsoffset", "0.3", "-i", media.wave("delayed.wav", 0.5, 440).getPath(), "-t", "0.9",
                "-c:v", "mpeg4", "-pix_fmt", "yuv420p", "-c:a", "aac", output.getPath()));
        return output;
    }

    private File surroundVideo() throws Exception {
        File output = media.file("surround.mp4");
        assertTrue(media.run("ffmpeg", "-y", "-loop", "1", "-framerate", "25", "-i", media.image().getPath(),
                "-i", media.wave("surround.wav", 0.5, 440).getPath(), "-t", "0.5", "-c:v", "mpeg4",
                "-pix_fmt", "yuv420p", "-ac", "6", "-c:a", "aac", output.getPath()));
        return output;
    }

    private File merge(String name, EpVideo... videos) throws Exception {
        File output = media.file(name);
        MediaTestSupport.Completion done = new MediaTestSupport.Completion();
        EpEditor.merge(Arrays.asList(videos), new EpEditor.OutputOption(output.getPath()), done);
        assertTrue("Merge failed: " + name, done.await());
        return output;
    }
}
