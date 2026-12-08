package Jni;

import android.media.MediaExtractor;
import android.media.MediaFormat;
import org.junit.Test;
import org.mockito.MockedConstruction;
import java.io.IOException;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

/**
 * 媒体信息同步查询的资源释放测试，以替身提取器覆盖成功、提前返回和异常分支。
 */
public class VideoUitlsTest {
    /**
     * 没有音轨时返回 0，仍必须释放查询所用的提取器。
     */
    @Test public void silentVideoReleasesChannelProbe() {
        try (MockedConstruction<MediaExtractor> construction = mockConstruction(MediaExtractor.class)) {
            assertEquals(0, VideoUitls.getChannelCount("silent.mp4"));
            verify(construction.constructed().get(0)).release();
        }
    }

    /**
     * 没有可用轨道时返回 0，不得绕过资源释放。
     */
    @Test public void noTracksReleasesDurationProbe() {
        try (MockedConstruction<MediaExtractor> construction = mockConstruction(MediaExtractor.class)) {
            assertEquals(0, VideoUitls.getDuration("empty.mp4"));
            verify(construction.constructed().get(0)).release();
        }
    }

    /**
     * 模拟设置数据源失败，检查时长和通道数查询均完成释放。
     */
    @Test public void sourceExceptionsReleaseBothProbes() {
        try (MockedConstruction<MediaExtractor> construction = mockConstruction(MediaExtractor.class,
                (extractor, context) -> doThrow(new IOException("bad input"))
                        .when(extractor).setDataSource("missing.mp4"))) {
            assertEquals(0, VideoUitls.getDuration("missing.mp4"));
            assertEquals(0, VideoUitls.getChannelCount("missing.mp4"));
            for (MediaExtractor extractor : construction.constructed()) verify(extractor).release();
        }
    }

    /**
     * 模拟读取轨道信息时的运行时异常，检查两个查询方法的 finally 路径。
     */
    @Test public void metadataExceptionsReleaseBothProbes() {
        try (MockedConstruction<MediaExtractor> construction = mockConstruction(MediaExtractor.class,
                (extractor, context) -> when(extractor.getTrackCount()).thenThrow(new IllegalStateException()))) {
            assertEquals(0, VideoUitls.getDuration("broken.mp4"));
            assertEquals(0, VideoUitls.getChannelCount("broken.mp4"));
            for (MediaExtractor extractor : construction.constructed()) verify(extractor).release();
        }
    }

    /**
     * 核对纯音频时长回退、正确通道数以及成功路径的资源释放。
     */
    @Test public void validAudioMetadataAndFallbackReleaseProbes() {
        MediaFormat audio = mock(MediaFormat.class);
        when(audio.getString(MediaFormat.KEY_MIME)).thenReturn("audio/aac");
        when(audio.containsKey(MediaFormat.KEY_DURATION)).thenReturn(true);
        when(audio.getLong(MediaFormat.KEY_DURATION)).thenReturn(1500000L);
        when(audio.containsKey(MediaFormat.KEY_CHANNEL_COUNT)).thenReturn(true);
        when(audio.getInteger(MediaFormat.KEY_CHANNEL_COUNT)).thenReturn(2);
        try (MockedConstruction<MediaExtractor> construction = mockConstruction(MediaExtractor.class,
                (extractor, context) -> {
                    when(extractor.getTrackCount()).thenReturn(1);
                    when(extractor.getTrackFormat(0)).thenReturn(audio);
                })) {
            assertEquals(1500000L, VideoUitls.getDuration("audio.aac"));
            assertEquals(2, VideoUitls.getChannelCount("audio.aac"));
            for (MediaExtractor extractor : construction.constructed()) verify(extractor).release();
        }
    }
}
