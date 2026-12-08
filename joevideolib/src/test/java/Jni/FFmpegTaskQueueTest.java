package Jni;

import org.junit.Test;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import VideoHandle.OnEditorListener;
import static org.junit.Assert.*;

public class FFmpegTaskQueueTest {
    private final ArrayDeque<Runnable> work = new ArrayDeque<>();
    private final List<String> started = new ArrayList<>();
    private final FFmpegTaskQueue queue = new FFmpegTaskQueue(new Executor() {
        @Override public void execute(Runnable task) { work.add(task); }
    }, new FFmpegTaskQueue.Runner() {
        @Override public int start(String[] commands) { started.add(commands[0]); return 0; }
    });

    @Test public void serializesAndPreservesEachTaskState() {
        RecordingListener first = new RecordingListener();
        RecordingListener second = new RecordingListener();
        String[] commands = {"first"};
        queue.submit(commands, 1000000, first);
        commands[0] = "mutated";
        queue.submit(new String[]{"second"}, 2000000, second);
        assertEquals(1, work.size());
        work.remove().run();
        queue.progress(0.5f);
        assertEquals(0.475f, first.progress.get(0), 0.00001f);
        assertTrue(second.progress.isEmpty());
        assertTrue(work.isEmpty());
        queue.complete(0);
        assertEquals(1, first.successes);
        work.remove().run();
        queue.progress(0.5f);
        assertEquals(0.2375f, second.progress.get(0), 0.00001f);
        queue.complete(1);
        assertEquals(1, second.failures);
        assertEquals(Arrays.asList("first", "second"), started);
    }

    @Test public void successCallbackCanSubmitNextTask() {
        final RecordingListener next = new RecordingListener();
        queue.submit(new String[]{"first"}, 1, new RecordingListener() {
            @Override public void onSuccess() {
                queue.submit(new String[]{"next"}, 1, next);
                assertTrue(work.isEmpty());
            }
        });
        work.remove().run();
        queue.complete(0);
        work.remove().run();
        queue.complete(0);
        assertEquals(1, next.successes);
    }

    @Test public void failureCallbackCanSubmitNextTask() {
        final RecordingListener next = new RecordingListener();
        queue.submit(new String[]{"first"}, 1, new RecordingListener() {
            @Override public void onFailure() { queue.submit(new String[]{"next"}, 1, next); }
        });
        work.remove().run();
        queue.complete(1);
        work.remove().run();
        queue.complete(0);
        assertEquals(1, next.successes);
    }

    @Test public void subsecondAndFractionalDurationsAreFiniteAndBounded() {
        RecordingListener listener = new RecordingListener();
        queue.submit(new String[]{"clip"}, 500000, listener);
        work.remove().run();
        queue.progress(0.1f);
        queue.progress(-1);
        queue.progress(100);
        queue.progress(Float.NaN);
        queue.progress(Float.POSITIVE_INFINITY);
        assertEquals(Arrays.asList(0.19f, 0f, 0.95f), listener.progress);
        queue.complete(0);
        assertEquals(1f, listener.progress.get(3), 0);
        queue.submit(new String[]{"fractional"}, 1500000, listener);
        work.remove().run();
        queue.progress(0.5f);
        assertEquals(0.95f / 3, listener.progress.get(4), 0.00001f);
    }

    @Test public void unknownDurationSuppressesIntermediateProgress() {
        RecordingListener listener = new RecordingListener();
        queue.submit(new String[]{"unknown"}, 0, listener);
        work.remove().run();
        queue.progress(1);
        assertTrue(listener.progress.isEmpty());
        queue.complete(0);
        assertEquals(Arrays.asList(1f), listener.progress);
    }

    @Test public void startFailureAndListenerExceptionsDoNotBlockQueue() {
        final RecordingListener failed = new RecordingListener();
        FFmpegTaskQueue failing = new FFmpegTaskQueue(new Executor() {
            @Override public void execute(Runnable task) { work.add(task); }
        }, new FFmpegTaskQueue.Runner() {
            int calls;
            @Override public int start(String[] commands) {
                if (++calls == 1) throw new UnsatisfiedLinkError("unavailable");
                return -1;
            }
        });
        failing.submit(new String[]{"first"}, 1, new RecordingListener() {
            @Override public void onFailure() { throw new IllegalStateException("listener"); }
        });
        failing.submit(new String[]{"second"}, 1, failed);
        work.remove().run();
        work.remove().run();
        assertEquals(1, failed.failures);
    }

    @Test public void concurrentSubmissionsStartOnlyOneNativeTask() throws Exception {
        final CountDownLatch ready = new CountDownLatch(8);
        final CountDownLatch go = new CountDownLatch(1);
        Thread[] threads = new Thread[8];
        for (int i = 0; i < threads.length; i++) {
            threads[i] = new Thread(new Runnable() {
                @Override public void run() {
                    ready.countDown();
                    try { go.await(); } catch (InterruptedException e) { throw new AssertionError(e); }
                    queue.submit(new String[]{"task"}, 1, new RecordingListener());
                }
            });
            threads[i].start();
        }
        assertTrue(ready.await(5, TimeUnit.SECONDS));
        go.countDown();
        for (Thread thread : threads) thread.join(5000);
        assertEquals(1, work.size());
        for (int i = 0; i < threads.length; i++) {
            work.remove().run();
            queue.complete(0);
        }
        assertEquals(8, started.size());
    }

    private static class RecordingListener implements OnEditorListener {
        final List<Float> progress = new ArrayList<>();
        int successes;
        int failures;
        @Override public void onProgress(float value) { progress.add(value); }
        @Override public void onSuccess() { successes++; }
        @Override public void onFailure() { failures++; }
    }
}
