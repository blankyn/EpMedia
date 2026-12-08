package VideoHandle;

import Jni.FFmpegCmd;
import Jni.FFmpegCommand;
import Jni.VideoUitls;
import android.content.Context;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 编辑命令准备的 JVM 测试，用替身隔离 JNI，覆盖快照、失败反馈和合并清单生命周期。
 */
public class EpEditorTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    /**
     * 确认剪辑参数表示持续时间，并以源媒体剩余长度限制预计输出时长。
     */
    @Test public void clipDurationUsesLengthAndRemainingSourceTime() {
        assertEquals(2000000, EpEditor.getOutputDuration(new EpVideo("in").clip(5, 2), 10000000));
        assertEquals(500000, EpEditor.getOutputDuration(new EpVideo("in").clip(9.5f, 2), 10000000));
        assertEquals(0, EpEditor.getOutputDuration(new EpVideo("in").clip(20, 2), 10000000));
        assertEquals(0, EpEditor.getOutputDuration(new EpVideo("in").clip(5, 2), 0));
    }

    /**
     * 确认单视频命令准备向执行层传递正确的剪辑微秒时长。
     */
    @Test public void execUsesCorrectClippedProgressDuration() {
        try (MockedStatic<VideoUitls> metadata = mockStatic(VideoUitls.class);
             MockedStatic<FFmpegCmd> runner = mockRunner()) {
            metadata.when(() -> VideoUitls.getDuration("in")).thenReturn(10000000L);
            EpEditor.exec(new EpVideo("in").clip(5, 2), new EpEditor.OutputOption("out.mp4"), listener());
            runner.verify(() -> FFmpegCmd.exec(any(String[].class), eq(2000000L), any(OnEditorListener.class)));
        }
    }

    /**
     * 复用输入配置合并两次，检查滤镜未被追加多余分隔符，进度时长使用剪辑结果。
     */
    @Test public void repeatedMergeDoesNotMutateFiltersAndUsesClippedDurations() {
        EpVideo first = new EpVideo("first").addFilter("hflip").clip(5, 2);
        EpVideo second = new EpVideo("second").addFilter("vflip").clip(9.5f, 2);
        List<String> filters = new ArrayList<>();
        MediaFormat audio = mock(MediaFormat.class);
        when(audio.getString(MediaFormat.KEY_MIME)).thenReturn("audio/aac");
        when(audio.getInteger(MediaFormat.KEY_CHANNEL_COUNT)).thenReturn(2);
        try (MockedConstruction<MediaExtractor> probes = mockConstruction(MediaExtractor.class,
                     (extractor, context) -> {
                         when(extractor.getTrackCount()).thenReturn(1);
                         when(extractor.getTrackFormat(0)).thenReturn(audio);
                     });
             MockedStatic<VideoUitls> metadata = mockStatic(VideoUitls.class);
             MockedStatic<FFmpegCmd> runner = mockRunner()) {
            metadata.when(() -> VideoUitls.getDuration(anyString())).thenReturn(10000000L);
            runner.when(() -> FFmpegCmd.exec(any(String[].class), anyLong(), any(OnEditorListener.class)))
                    .thenAnswer(invocation -> {
                        List<String> commands = Arrays.asList((String[]) invocation.getArgument(0));
                        filters.add(commands.get(commands.indexOf("-filter_complex") + 1));
                        assertEquals(2500000L, (long) invocation.getArgument(1));
                        return null;
                    });
            for (int i = 0; i < 2; i++) {
                EpEditor.merge(Arrays.asList(first, second), new EpEditor.OutputOption("out.mp4"), listener());
            }
            assertEquals("hflip", first.getFilters().toString());
            assertEquals("vflip", second.getFilters().toString());
            assertEquals(2, filters.size());
            assertEquals(filters.get(0), filters.get(1));
            for (MediaExtractor probe : probes.constructed()) verify(probe).release();
        }
    }

    /**
     * 音乐输入探测失败时只报告一次失败，释放提取器且不启动原生执行。
     */
    @Test public void invalidMusicInputReleasesProbeAndReportsFailureOnce() {
        OnEditorListener listener = listener();
        try (MockedConstruction<MediaExtractor> probes = mockConstruction(MediaExtractor.class,
                     (extractor, context) -> doThrow(new IOException("missing"))
                             .when(extractor).setDataSource(anyString()));
             MockedStatic<FFmpegCmd> runner = mockRunner()) {
            EpEditor.music("missing", "audio", "out", 1, 1, listener);
            verify(listener).onFailure();
            verifyNoMoreInteractions(listener);
            verify(probes.constructed().get(0)).release();
            runner.verify(() -> FFmpegCmd.exec(any(String[].class), anyLong(), any(OnEditorListener.class)), never());
        }
    }

    /**
     * 合并输入探测异常时释放资源、回调失败，并停止命令启动。
     */
    @Test public void invalidMergeInputReleasesProbeAndReportsFailureOnce() {
        OnEditorListener listener = listener();
        try (MockedConstruction<MediaExtractor> probes = mockConstruction(MediaExtractor.class,
                     (extractor, context) -> doThrow(new IllegalStateException("broken"))
                             .when(extractor).getTrackCount());
             MockedStatic<FFmpegCmd> runner = mockRunner()) {
            EpEditor.merge(Arrays.asList(new EpVideo("first"), new EpVideo("second")),
                    new EpEditor.OutputOption("out"), listener);
            verify(listener).onFailure();
            verifyNoMoreInteractions(listener);
            verify(probes.constructed().get(0)).release();
            runner.verify(() -> FFmpegCmd.exec(any(String[].class), anyLong(), any(OnEditorListener.class)), never());
        }
    }

    /**
     * 混合输入的静音片段无法定时时，应失败而不是创建无限静音滤镜。
     */
    @Test public void mixedMergeRejectsUnknownSilenceDurationWithoutStartingUnboundedTask() {
        OnEditorListener listener = listener();
        MediaFormat audio = mock(MediaFormat.class);
        when(audio.getString(MediaFormat.KEY_MIME)).thenReturn("audio/aac");
        when(audio.getInteger(MediaFormat.KEY_CHANNEL_COUNT)).thenReturn(2);
        try (MockedConstruction<MediaExtractor> probes = mockConstruction(MediaExtractor.class,
                     (extractor, context) -> {
                         when(extractor.getTrackCount()).thenReturn(context.getCount() == 1 ? 1 : 0);
                         when(extractor.getTrackFormat(0)).thenReturn(audio);
                     });
             MockedStatic<VideoUitls> metadata = mockStatic(VideoUitls.class);
             MockedStatic<FFmpegCmd> runner = mockRunner()) {
            metadata.when(() -> VideoUitls.getDuration("voiced")).thenReturn(1000000L);
            metadata.when(() -> VideoUitls.getDuration("unknown")).thenReturn(0L);
            EpEditor.merge(Arrays.asList(new EpVideo("voiced"), new EpVideo("unknown")),
                    new EpEditor.OutputOption("out"), listener);
            verify(listener).onFailure();
            verifyNoMoreInteractions(listener);
            assertEquals(2, probes.constructed().size());
            for (MediaExtractor probe : probes.constructed()) verify(probe).release();
            runner.verify(() -> FFmpegCmd.exec(any(String[].class), anyLong(), any(OnEditorListener.class)), never());
        }
    }

    /**
     * 检查多个任务拥有不同清单，且成功和失败回调均在清单清理之后发生。
     */
    @Test public void concatRequestsHaveIndependentFilesAndCleanupOnBothOutcomes() throws Exception {
        Context context = mock(Context.class);
        when(context.getApplicationContext()).thenReturn(context);
        when(context.getCacheDir()).thenReturn(temporary.getRoot());
        List<File> files = new ArrayList<>();
        List<OnEditorListener> callbacks = new ArrayList<>();
        OnEditorListener first = listener();
        OnEditorListener second = listener();
        try (MockedStatic<VideoUitls> metadata = mockStatic(VideoUitls.class);
             MockedStatic<FFmpegCmd> runner = mockRunner()) {
            runner.when(() -> FFmpegCmd.exec(any(String[].class), anyLong(), any(OnEditorListener.class)))
                    .thenAnswer(invocation -> {
                        List<String> commands = Arrays.asList((String[]) invocation.getArgument(0));
                        files.add(new File(commands.get(commands.indexOf("-i") + 1)));
                        callbacks.add(invocation.getArgument(2));
                        return null;
                    });
            List<EpVideo> videos = Arrays.asList(new EpVideo("/a b.mp4"), new EpVideo("/c'd.mp4"));
            EpEditor.mergeByLc(context, videos, new EpEditor.OutputOption("one.mp4"), first);
            EpEditor.mergeByLc(context, videos, new EpEditor.OutputOption("two.mp4"), second);
            assertNotEquals(files.get(0), files.get(1));
            for (File file : files) {
                assertEquals("file '/a b.mp4'\nfile '/c'\\''d.mp4'\n",
                        new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
            }
            callbacks.get(0).onSuccess();
            assertFalse(files.get(0).exists());
            assertTrue(files.get(1).exists());
            callbacks.get(1).onFailure();
            assertFalse(files.get(1).exists());
            verify(first).onSuccess();
            verify(second).onFailure();
        }
    }

    /**
     * 清单内容非法时检查失败反馈、文件清理和原生启动被跳过。
     */
    @Test public void concatWriteFailureReportsFailureAndDoesNotStartNativeTask() throws Exception {
        Context context = mock(Context.class);
        when(context.getApplicationContext()).thenReturn(context);
        when(context.getCacheDir()).thenReturn(temporary.getRoot());
        OnEditorListener listener = listener();
        try (MockedStatic<FFmpegCmd> runner = mockRunner()) {
            EpEditor.mergeByLc(context, Arrays.asList(new EpVideo("bad\npath")),
                    new EpEditor.OutputOption("out"), listener);
            verify(listener).onFailure();
            runner.verify(() -> FFmpegCmd.exec(any(String[].class), anyLong(), any(OnEditorListener.class)), never());
            assertEquals(0, new File(temporary.getRoot(), "EpVideos").list().length);
        }
    }

    /**
     * 逐一调用所有编辑入口，确认只提交工厂，不在当前线程打开媒体或获取缓存目录。
     */
    @Test public void everyEditorEntryPointDefersMediaAndFilePreparation() {
        List<FFmpegCommand.Factory> queued = new ArrayList<>();
        Context context = mock(Context.class);
        when(context.getApplicationContext()).thenReturn(context);
        try (MockedStatic<FFmpegCmd> runner = mockStatic(FFmpegCmd.class);
             MockedStatic<VideoUitls> metadata = mockStatic(VideoUitls.class);
             MockedConstruction<MediaExtractor> probes = mockConstruction(MediaExtractor.class)) {
            runner.when(() -> FFmpegCmd.exec(any(FFmpegCommand.Factory.class), any(OnEditorListener.class)))
                    .thenAnswer(invocation -> { queued.add(invocation.getArgument(0)); return null; });
            EpVideo video = new EpVideo("in");
            EpEditor.OutputOption output = new EpEditor.OutputOption("out");
            EpEditor.exec(video, output, listener());
            EpEditor.merge(Arrays.asList(video, video), output, listener());
            EpEditor.mergeByLc(context, Arrays.asList(video, video), output, listener());
            EpEditor.music("in", "music", "out", 1, 1, listener());
            EpEditor.demuxer("in", "out", EpEditor.Format.MP3, listener());
            EpEditor.reverse("in", "out", true, true, listener());
            EpEditor.changePTS("in", "out", 2, EpEditor.PTS.ALL, listener());
            EpEditor.video2pic("in", "out", 64, 64, 1, listener());
            EpEditor.pic2video("in", "out", 64, 64, 25, listener());
            assertEquals(9, queued.size());
            assertTrue(probes.constructed().isEmpty());
            metadata.verifyNoInteractions();
            verify(context, never()).getCacheDir();
        }
    }

    /**
     * 提交后修改视频、图片和输出对象，验证后台准备仍使用提交时的配置。
     */
    @Test public void queuedInputsAreSnapshotsOfMutableVideoAndOutputOptions() throws Exception {
        List<FFmpegCommand.Factory> queued = new ArrayList<>();
        try (MockedStatic<FFmpegCmd> runner = mockStatic(FFmpegCmd.class);
             MockedStatic<VideoUitls> metadata = mockStatic(VideoUitls.class)) {
            runner.when(() -> FFmpegCmd.exec(any(FFmpegCommand.Factory.class), any(OnEditorListener.class)))
                    .thenAnswer(invocation -> { queued.add(invocation.getArgument(0)); return null; });
            metadata.when(() -> VideoUitls.getDuration("in")).thenReturn(10000000L);
            EpDraw draw = new EpDraw("logo.png", 0, 0, 16, 16, false);
            draw.setPicFilter("hflip");
            EpVideo video = new EpVideo("in").clip(1, 2).addDraw(draw);
            EpEditor.OutputOption option = new EpEditor.OutputOption("original.mp4");
            option.setWidth(64); option.setHeight(64);
            EpEditor.exec(video, option, listener());
            video.clip(5, 3).addFilter("negate");
            video.getEpDraws().clear(); draw.setPicFilter("vflip");
            option.setWidth(128); option.outPath = "changed.mp4";
            try (FFmpegCommand command = queued.get(0).prepare()) {
                List<String> args = Arrays.asList(command.getArguments());
                assertEquals("1.0", args.get(args.indexOf("-ss") + 1));
                assertEquals("original.mp4", args.get(args.size() - 1));
                assertTrue(args.contains("logo.png"));
                String filter = args.get(args.indexOf("-filter_complex") + 1);
                assertTrue(filter.contains("scale=64:64"));
                assertTrue(filter.contains("hflip"));
                assertFalse(filter.contains("negate"));
            }
        }
    }

    /**
     * 在测试线程执行准备工厂，保留真实命令构建，但将原生启动替换为可验证调用。
     * 此替身用于准备逻辑测试；真实后台调度和线程归属由队列及设备测试独立覆盖。
     */
    private static MockedStatic<FFmpegCmd> mockRunner() {
        MockedStatic<FFmpegCmd> runner = mockStatic(FFmpegCmd.class);
        runner.when(() -> FFmpegCmd.getVideoTimelineDuration(anyString()))
                .thenAnswer(invocation -> VideoUitls.getDuration(invocation.getArgument(0)));
        runner.when(() -> FFmpegCmd.exec(any(FFmpegCommand.Factory.class), any(OnEditorListener.class)))
                .thenAnswer(invocation -> {
                    OnEditorListener listener = invocation.getArgument(1);
                    FFmpegCommand prepared;
                    try {
                        prepared = ((FFmpegCommand.Factory) invocation.getArgument(0)).prepare();
                    } catch (Exception error) {
                        listener.onFailure();
                        return null;
                    }
                    FFmpegCmd.exec(prepared.getArguments(), prepared.getDuration(), new OnEditorListener() {
                        @Override public void onSuccess() { prepared.close(); listener.onSuccess(); }
                        @Override public void onFailure() { prepared.close(); listener.onFailure(); }
                        @Override public void onProgress(float progress) { listener.onProgress(progress); }
                    });
                    return null;
                });
        return runner;
    }

    /**
     * 为每次提交创建独立监听器替身，便于检查终态次数和是否出现额外回调。
     */
    private static OnEditorListener listener() { return mock(OnEditorListener.class); }
}
