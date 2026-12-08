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

    synchronized void submit(String[] commands, long duration, OnEditorListener listener) {
        if (commands == null || commands.length == 0 || listener == null) {
            throw new IllegalArgumentException("Commands and listener are required");
        }
        for (String command : commands) {
            if (command == null) {
                throw new IllegalArgumentException("Command arguments must not be null");
            }
        }
        pending.add(new Task(commands.clone(), duration, listener));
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
                    result = runner.start(task.commands);
                } catch (RuntimeException | LinkageError error) {
                    LOGGER.log(Level.WARNING, "Unable to start FFmpeg", error);
                    result = -1;
                }
                if (result != 0) {
                    complete(result);
                }
            }
        });
    }

    synchronized void progress(float seconds) {
        if (active == null || completing || active.duration <= 0
                || Float.isNaN(seconds) || Float.isInfinite(seconds)) {
            return;
        }
        float progress = (float) Math.max(0, Math.min(0.95,
                seconds * 1000000.0 / active.duration * 0.95));
        notifyProgress(active.listener, progress);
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
        final String[] commands;
        final long duration;
        final OnEditorListener listener;

        Task(String[] commands, long duration, OnEditorListener listener) {
            this.commands = commands;
            this.duration = duration;
            this.listener = listener;
        }
    }
}
