package Jni;

import java.util.concurrent.atomic.AtomicBoolean;

/** A prepared command and the resources owned by that invocation. */
public final class FFmpegCommand implements java.io.Closeable {
    public interface Factory {
        FFmpegCommand prepare() throws Exception;
    }

    private final String[] arguments;
    final long duration;
    private final Runnable cleanup;
    private final AtomicBoolean closed = new AtomicBoolean();

    public FFmpegCommand(String[] arguments, long duration) {
        this(arguments, duration, null);
    }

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

    public String[] getArguments() { return arguments.clone(); }

    public long getDuration() { return duration; }

    @Override public void close() {
        if (closed.compareAndSet(false, true) && cleanup != null) cleanup.run();
    }
}
