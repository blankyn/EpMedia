package Jni;

import java.util.ArrayDeque;
import java.util.concurrent.Executor;
import java.util.logging.Level;
import java.util.logging.Logger;

import VideoHandle.OnEditorListener;

/**
 * 将准备、异步原生执行和完成回调串行化的任务调度器。
 * 队列状态由实例锁保护，准备工作交给执行器，外部回调在锁外执行。
 */
final class FFmpegTaskQueue {
    /**
     * 可替换的原生启动器，便于用 JVM 测试隔离 JNI；返回 0 表示已启动。
     */
    interface Runner {
        /**
         * 启动异步命令；成功后应由原生完成回调推进队列，启动失败返回非零。
         */
        int start(String[] commands);
    }

    private static final Logger LOGGER = Logger.getLogger(FFmpegTaskQueue.class.getName());
    /**
     * 按提交顺序保存待执行任务，仅在持有实例锁时访问。
     */
    private final ArrayDeque<Task> pending = new ArrayDeque<>();
    private final Executor executor;
    private final Runner runner;
    /**
     * 当前占用执行权的任务，包含准备期、执行期和完成回调期。
     */
    private Task active;
    /**
     * 终态回调正在执行的标记，阻止重复完成和回调重入时提前启动下一项。
     */
    private boolean completing;

    /**
     * 注入后台执行器和启动器；生产环境使用单线程执行器，测试可控制任务推进。
     */
    FFmpegTaskQueue(Executor executor, Runner runner) {
        this.executor = executor;
        this.runner = runner;
    }

    /**
     * 将现成参数包装成工厂，复用同一排队路径；此处只复制参数，不执行媒体 IO。
     */
    void submit(String[] commands, long duration, OnEditorListener listener) {
        final FFmpegCommand command = new FFmpegCommand(commands, duration);
        submit(new FFmpegCommand.Factory() {
            @Override
            public FFmpegCommand prepare() {
                return command;
            }
        }, listener);
    }

    /**
     * 登记工厂和监听器；不在提交线程调用工厂，确保慢探测不会阻塞 UI。
     */
    synchronized void submit(FFmpegCommand.Factory factory, OnEditorListener listener) {
        if (factory == null || listener == null) {
            throw new IllegalArgumentException("Preparation and listener are required");
        }
        pending.add(new Task(factory, listener));
        startNext();
    }

    /**
     * 在没有活动任务时选取队首并安排后台准备；调用方必须持有实例锁。
     */
    private void startNext() {
        if (active != null || pending.isEmpty()) {
            return;
        }
        final Task task = pending.remove();
        active = task;
        executor.execute(new Runnable() {
            @Override
            public void run() {
                int result;
                try {
                    FFmpegCommand command = task.factory.prepare();
                    if (command == null)
                        throw new IllegalStateException("Preparation returned no command");
                    synchronized (FFmpegTaskQueue.this) {
                        task.command = command;
                    }
                    result = runner.start(command.getArguments());
                } catch (Exception | LinkageError error) {
                    LOGGER.log(Level.WARNING, "Unable to start FFmpeg", error);
                    result = -1;
                }
                if (result != 0) {
                    complete(result);
                }
            }
        });
    }

    /**
     * 将原生秒数换算到 0～0.95；未知时长、无效数值和终态期间的进度会被忽略。
     * 监听器在释放实例锁后调用，避免耗时监听器阻塞其他线程提交任务。
     */
    void progress(float seconds) {
        final OnEditorListener listener;
        final float progress;
        synchronized (this) {
            if (active == null || completing || active.command == null || active.command.duration <= 0
                    || Float.isNaN(seconds) || Float.isInfinite(seconds)) {
                return;
            }
            listener = active.listener;
            progress = (float) Math.max(0, Math.min(0.95,
                    seconds * 1000000.0 / active.command.duration * 0.95));
        }
        notifyProgress(listener, progress);
    }

    /**
     * 接收一次终态：先尝试清理资源，再通知监听器，最后释放执行权并推进下一项。
     * 回调中新提交的任务仍会排队，不会覆盖当前监听器。
     */
    void complete(int result) {
        final Task task;
        synchronized (this) {
            if (active == null || completing) {
                return;
            }
            task = active;
            completing = true;
        }
        try {
            if (task.command != null) {
                try {
                    task.command.close();
                } catch (RuntimeException error) {
                    LOGGER.log(Level.WARNING, "FFmpeg resource cleanup failed", error);
                }
            }
            if (result == 0) {
                notifyProgress(task.listener, 1);
                task.listener.onSuccess();
            } else {
                task.listener.onFailure();
            }
        } catch (RuntimeException error) {
            LOGGER.log(Level.WARNING, "FFmpeg completion listener failed", error);
        } finally {
            synchronized (this) {
                active = null;
                completing = false;
                startNext();
            }
        }
    }

    /**
     * 隔离进度监听器的运行时异常，避免应用回调异常中断调度。
     */
    private static void notifyProgress(OnEditorListener listener, float progress) {
        try {
            listener.onProgress(progress);
        } catch (RuntimeException error) {
            LOGGER.log(Level.WARNING, "FFmpeg progress listener failed", error);
        }
    }

    /**
     * 一次提交的内部记录；准备工厂和监听器固定，命令在后台准备成功后发布。
     */
    private static final class Task {
        final FFmpegCommand.Factory factory;
        final OnEditorListener listener;
        FFmpegCommand command;

        /**
         * 记录提交时的工厂和监听器，准备结果将在工作线程执行时补充。
         */
        Task(FFmpegCommand.Factory factory, OnEditorListener listener) {
            this.factory = factory;
            this.listener = listener;
        }
    }
}
