package Jni;

import java.util.ArrayDeque;
import java.util.concurrent.Executor;
import java.util.logging.Level;
import java.util.logging.Logger;

import VideoHandle.OnEditorListener;

/** Serializes the asynchronous native runner, including completion callbacks. */
final class FFmpegTaskQueue {
    interface Runner {
        int start(String[] commands);
    }

    private static final Logger LOGGER = Logger.getLogger(FFmpegTaskQueue.class.getName());
    private final ArrayDeque<Task> pending = new ArrayDeque<>();
    private final Executor executor;
    private final Runner runner;
    private Task active;
    private boolean completing;

    FFmpegTaskQueue(Executor executor, Runner runner) {
        this.executor = executor;
        this.runner = runner;
    }

    void submit(String[] commands, long duration, OnEditorListener listener) {
        final FFmpegCommand command = new FFmpegCommand(commands, duration);
        submit(new FFmpegCommand.Factory() {
            @Override public FFmpegCommand prepare() { return command; }
        }, listener);
    }

    synchronized void submit(FFmpegCommand.Factory factory, OnEditorListener listener) {
        if (factory == null || listener == null) {
            throw new IllegalArgumentException("Preparation and listener are required");
        }
        pending.add(new Task(factory, listener));
        startNext();
    }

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
                    if (command == null) throw new IllegalStateException("Preparation returned no command");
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

    private static void notifyProgress(OnEditorListener listener, float progress) {
        try {
            listener.onProgress(progress);
        } catch (RuntimeException error) {
            LOGGER.log(Level.WARNING, "FFmpeg progress listener failed", error);
        }
    }

    private static final class Task {
        final FFmpegCommand.Factory factory;
        final OnEditorListener listener;
        FFmpegCommand command;

        Task(FFmpegCommand.Factory factory, OnEditorListener listener) {
            this.factory = factory;
            this.listener = listener;
        }
    }
}
