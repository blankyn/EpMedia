package Jni;



import VideoHandle.OnEditorListener;
import androidx.annotation.Keep;
import androidx.annotation.VisibleForTesting;
import androidx.annotation.WorkerThread;



/**
 * FFmpeg 的 Java/JNI 门面，将命令准备、原生执行和完成回调纳入同一串行队列。
 *
 * <p>Copyright (C), 1999-2023
 * <p>创建时间：2025/11/22 13:58
 *
 * @author qfmeng6@163.com
 */
@Keep
public class FFmpegCmd {
    /**
     * 进程内唯一执行队列，避免多个 FFmpeg 实例并发修改原生全局状态。
     */
    private static final FFmpegTaskQueue TASKS = new FFmpegTaskQueue(
            java.util.concurrent.Executors.newSingleThreadExecutor(),
            new FFmpegTaskQueue.Runner() {
                @Override
                public int start(String[] commands) {
                    NativeLibraries.ensureLoaded();
                    return execNative(commands.length, commands);
                }
            });

    // 延迟到队列工作线程加载原生库，使加载失败也能进入任务失败回调。
    /**
     * 延迟加载原生依赖；正常编辑路径在队列工作线程触发加载并报告加载失败。
     */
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

        /**
         * 触发本类静态初始化，依次加载编解码组件和命令执行库。
         */
        static void ensureLoaded() { }
    }

	/**
	 * 兼容旧版无监听器入口；命令仍按队列顺序异步执行。
	 * @param argc 参数数量，必须与 argv 长度一致
	 * @param argv 完整参数数组，首项通常为 ffmpeg
	 * @return 0 表示已接受排队，-1 表示参数数量不合法；不代表转码结果
	 */
	@Keep
    public static int exec(int argc, String[] argv) {
        if (argv == null || argc <= 0 || argc != argv.length) {
            return -1;
        }
        // 兼容入口也必须串行排队；返回 0 仅表示已接受，执行结果应通过监听器重载获取。
        exec(argv, 0, new OnEditorListener() {
            @Override public void onSuccess() { }
            @Override public void onFailure() { }
            @Override public void onProgress(float progress) { }
        });
        return 0;
    }

    /**
     * 启动一次原生异步执行；仅由队列工作线程调用，非零返回值表示启动失败。
     */
    @Keep
    private static native int execNative(int argc, String[] argv);

	/**
	 * 保留的兼容取消入口，会先加载原生库。
	 * 当前原生取消函数尚未实际终止任务，调用此方法不能视为任务已取消。
	 */
	@Keep
	@VisibleForTesting
    public static void exit() {
        NativeLibraries.ensureLoaded();
        exitNative();
    }

    /**
     * 调用原生取消占位实现，不产生已取消的终态回调。
     */
    @Keep
    private static native void exitNative();

    /**
     * 使用执行端的 FFmpeg 解复用器探测视频在输入公共时间轴上的结束时刻，单位微秒。
     * 包含视频轨道相对输入起点的前导间隔；未知时长返回 0，无法探测则抛出异常。
     * 合并准备在队列工作线程调用，避免使用不同提取器的时间原点计算补齐长度。
     */
    @WorkerThread
    public static long getVideoTimelineDuration(String source) {
        if (source == null) throw new IllegalArgumentException("Source is required");
        NativeLibraries.ensureLoaded();
        long duration = probeVideoTimelineDurationNative(source);
        if (duration < 0) throw new IllegalArgumentException("Unable to probe video timeline");
        return duration;
    }

    @Keep
    private static native long probeVideoTimelineDurationNative(String source);

    /**
     * JNI 完成回调，将原生返回码交给当前任务；0 为成功，其余为失败。
     */
    @Keep
    public static void onExecuted(int ret) {
        TASKS.complete(ret);
    }

    /**
     * JNI 进度回调；参数为已处理的秒数，由队列换算为归一化进度。
     */
    @Keep
    public static void onProgress(float progress) {
        TASKS.progress(progress);
    }


	/**
	 * 提交已构造的命令，复制参数数组后按顺序执行。
	 * @param cmds 完整 argv 参数，包括首项 ffmpeg
	 * @param duration 预计输出时长，单位微秒；非正值表示未知时长
	 * @param listener 工作线程监听器，不得为 null
	 */
	@Keep
	public static void exec(String[] cmds, long duration, OnEditorListener listener) {
        TASKS.submit(cmds, duration, listener);
    }
    /**
     * 提交需要后台准备的任务；工厂在轮到该任务时执行，准备失败统一回调 onFailure。
     * 准备工厂应返回命令对象，资源清理由该对象管理。
     */
    public static void exec(FFmpegCommand.Factory factory, OnEditorListener listener) {
        TASKS.submit(factory, listener);
    }

}
