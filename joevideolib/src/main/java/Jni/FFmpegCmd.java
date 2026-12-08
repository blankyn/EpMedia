package Jni;



import VideoHandle.OnEditorListener;
import androidx.annotation.Keep;
import androidx.annotation.VisibleForTesting;



/**
 * Copyright (C), 1999-2023
 * <p>
 * @author qfmeng6@163.com
 * @date 2025/11/22 13:58
 * <p>
 * @description:
 * <p>
 * @version:
 * @revise:
 *
 */
@Keep
public class FFmpegCmd {
    private static final FFmpegTaskQueue TASKS = new FFmpegTaskQueue(
            java.util.concurrent.Executors.newSingleThreadExecutor(),
            new FFmpegTaskQueue.Runner() {
                @Override
                public int start(String[] commands) {
                    NativeLibraries.ensureLoaded();
                    return execNative(commands.length, commands);
                }
            });

    // Load on the queue worker so loading failures produce a terminal callback.
    private static final class NativeLibraries {
        static {
            System.loadLibrary("avutil");
            System.loadLibrary("avcodec");
            System.loadLibrary("swresample");
            System.loadLibrary("avformat");
            System.loadLibrary("swscale");
            System.loadLibrary("avfilter");
            System.loadLibrary("avdevice");
            System.loadLibrary("ffmpeg-exec");
        }

        static void ensureLoaded() { }
    }

	/**
	 * 调用底层执行
	 *
	 * @param argc
	 * @param argv
	 * @return
	 */
	@Keep
    public static int exec(int argc, String[] argv) {
        if (argv == null || argc <= 0 || argc != argv.length) {
            return -1;
        }
        // Keep the legacy entry point serialized too. Zero means accepted, as
        // execution is asynchronous; use the listener overload for outcomes.
        exec(argv, 0, new OnEditorListener() {
            @Override public void onSuccess() { }
            @Override public void onFailure() { }
            @Override public void onProgress(float progress) { }
        });
        return 0;
    }

    @Keep
    private static native int execNative(int argc, String[] argv);

	@Keep
	@VisibleForTesting
    public static void exit() {
        NativeLibraries.ensureLoaded();
        exitNative();
    }

    @Keep
    private static native void exitNative();

    @Keep
    public static void onExecuted(int ret) {
        TASKS.complete(ret);
    }

    @Keep
    public static void onProgress(float progress) {
        TASKS.progress(progress);
    }


	/**
	 * 执行ffmoeg命令
	 *
	 * @param cmds
	 * @param listener
	 */
	@Keep
	public static void exec(String[] cmds, long duration, OnEditorListener listener) {
        TASKS.submit(cmds, duration, listener);
    }
    /** Preparation runs on the same worker and in the same order as native execution. */
    public static void exec(FFmpegCommand.Factory factory, OnEditorListener listener) {
        TASKS.submit(factory, listener);
    }

}
