package Jni;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 后台准备完成后的命令快照，封装 argv、微秒时长及本次任务拥有的清理动作。
 * 参数数组对外保持隔离；队列在原生执行结束或启动失败后、终态回调前调用 close。
 */
public final class FFmpegCommand implements java.io.Closeable {
    /**
     * 后台准备工厂；只能在工作线程执行探测或文件操作，返回可执行的命令对象。
     */
    public interface Factory {
        /**
         * 构造本次任务的命令；准备过程中抛出的异常由队列转换为失败回调。
         * 工厂抛出异常前，应自行清理尚未交给命令对象的临时资源。
         */
        FFmpegCommand prepare() throws Exception;
    }

    /**
     * 完整参数快照，构造和读取时均复制数组，避免外部修改影响已提交任务。
     */
    private final String[] arguments;
    /**
     * 预计输出时长，单位微秒；非正值时跳过中间进度换算。
     */
    final long duration;
    /**
     * 可选清理动作，例如删除合并清单；不能替代工厂失败路径的局部清理。
     */
    private final Runnable cleanup;
    /**
     * 保证原生失败、重复关闭等路径最多触发一次清理。
     */
    private final AtomicBoolean closed = new AtomicBoolean();

    /**
     * 创建不附带临时资源的命令快照，duration 使用微秒。
     */
    public FFmpegCommand(String[] arguments, long duration) {
        this(arguments, duration, null);
    }

    /**
     * 创建命令并接管清理动作；要求参数数组非空且各参数均非 null。
     * @param arguments 完整 FFmpeg 参数数组
     * @param duration 预计输出时长，单位微秒
     * @param cleanup 可为空的清理动作，将在完成回调前执行
     */
    public FFmpegCommand(String[] arguments, long duration, Runnable cleanup) {
        if (arguments == null || arguments.length == 0) {
            throw new IllegalArgumentException("Commands are required");
        }
        for (String argument : arguments) {
            if (argument == null) throw new IllegalArgumentException("Null command argument");
        }
        this.arguments = arguments.clone();
        this.duration = duration;
        this.cleanup = cleanup;
    }

    /**
     * 返回参数数组副本，调用方修改副本不会改变命令快照。
     */
    public String[] getArguments() { return arguments.clone(); }

    /**
     * 返回预计输出时长，单位微秒；非正值表示未知。
     */
    public long getDuration() { return duration; }

    /**
     * 幂等释放命令拥有的临时资源；清理动作的运行时异常交由调用方处理。
     */
    @Override public void close() {
        if (closed.compareAndSet(false, true) && cleanup != null) cleanup.run();
    }
}
