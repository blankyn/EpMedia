package Jni;

import org.junit.Test;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import VideoHandle.OnEditorListener;
import static org.junit.Assert.*;

/**
 * 任务队列的纯 JVM 回归测试，使用可控执行器验证顺序、回调重入及资源所有权。
 */
public class FFmpegTaskQueueTest {
    /**
     * 手动推进的执行器任务列表；测试提交后可先断言状态，再决定何时开始准备。
     */
    private final ArrayDeque<Runnable> work = new ArrayDeque<>();
    /**
     * 记录模拟启动器实际收到的命令，用于区分排队与原生启动。
     */
    private final List<String> started = new ArrayList<>();
    private final FFmpegTaskQueue queue = new FFmpegTaskQueue(new Executor() {
        @Override public void execute(Runnable task) { work.add(task); }
    }, new FFmpegTaskQueue.Runner() {
        @Override public int start(String[] commands) { started.add(commands[0]); return 0; }
    });

    /**
     * 验证每个任务独占命令和时长，提交后的数组修改不影响已排队任务。
     */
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

    /**
     * 验证成功回调中可提交下一任务，且当前回调结束前不会提前启动。
     */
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

    /**
     * 验证失败回调中新提交的任务仍会收到终态通知。
     */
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

    /**
     * 覆盖亚秒及非整秒时长，防止整数截断导致无限或越界进度。
     */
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

    /**
     * 未知时长不产生无法解释的中间进度，但成功时仍发送 1。
     */
    @Test public void unknownDurationSuppressesIntermediateProgress() {
        RecordingListener listener = new RecordingListener();
        queue.submit(new String[]{"unknown"}, 0, listener);
        work.remove().run();
        queue.progress(1);
        assertTrue(listener.progress.isEmpty());
        queue.complete(0);
        assertEquals(Arrays.asList(1f), listener.progress);
    }

    /**
     * 模拟原生加载失败和应用回调异常，验证队列仍能处理后续任务。
     */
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

    /**
     * 同时提交多个任务，确认任一时刻只会安排一个原生执行。
     */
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

    /**
     * 验证准备工厂延迟执行，且探测失败不会阻塞后续准备和启动。
     */
    @Test public void preparationStaysInSubmissionOrderAndFailuresReleaseQueue() {
        List<String> prepared = new ArrayList<>();
        RecordingListener failed = new RecordingListener();
        queue.submit(() -> {
            prepared.add("first");
            throw new java.io.IOException("probe failed");
        }, failed);
        queue.submit(() -> {
            prepared.add("second");
            return new FFmpegCommand(new String[]{"second"}, 1);
        }, new RecordingListener());
        assertTrue(prepared.isEmpty());
        work.remove().run();
        assertEquals(Arrays.asList("first"), prepared);
        assertEquals(1, failed.failures);
        work.remove().run();
        assertEquals(Arrays.asList("first", "second"), prepared);
        assertEquals(Arrays.asList("second"), started);
        queue.complete(0);
    }

    /**
     * 验证原生启动失败时先清理再回调，重复完成或关闭也不会重复释放。
     */
    @Test public void commandCleanupPrecedesCallbackAndRunsOnceOnStartFailure() {
        AtomicInteger cleanup = new AtomicInteger();
        RecordingListener listener = new RecordingListener() {
            @Override public void onFailure() {
                assertEquals(1, cleanup.get());
                super.onFailure();
            }
        };
        FFmpegTaskQueue failing = new FFmpegTaskQueue(work::add, arguments -> -1);
        FFmpegCommand command = new FFmpegCommand(new String[]{"cmd"}, 1, cleanup::incrementAndGet);
        failing.submit(() -> command, listener);
        work.remove().run();
        failing.complete(1);
        command.close();
        assertEquals(1, listener.failures);
        assertEquals(1, cleanup.get());
    }

    /**
     * 用门闩暂停后台准备，确认提交已返回且工厂不在调用线程执行。
     */
    @Test public void preparationUsesWorkerAndDoesNotBlockSubmission() throws Exception {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1), finished = new CountDownLatch(1);
        AtomicReference<Thread> worker = new AtomicReference<>();
        FFmpegTaskQueue asynchronous = new FFmpegTaskQueue(executor, arguments -> -1);
        try {
            asynchronous.submit(() -> {
                worker.set(Thread.currentThread());
                entered.countDown();
                if (!release.await(5, TimeUnit.SECONDS)) throw new java.io.IOException("timeout");
                return new FFmpegCommand(new String[]{"cmd"}, 1);
            }, new RecordingListener() {
                @Override public void onFailure() { finished.countDown(); }
            });
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            assertNotSame(Thread.currentThread(), worker.get());
            release.countDown();
            assertTrue(finished.await(5, TimeUnit.SECONDS));
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    /**
     * 暂停进度监听器，验证新任务提交不会等待监听器持有队列锁。
     */
    @Test public void blockedProgressListenerDoesNotBlockNewSubmissions() throws Exception {
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1), submitted = new CountDownLatch(1);
        queue.submit(new String[]{"first"}, 1000000, new RecordingListener() {
            @Override public void onProgress(float progress) {
                entered.countDown();
                try { release.await(5, TimeUnit.SECONDS); }
                catch (InterruptedException error) { Thread.currentThread().interrupt(); }
            }
        });
        work.remove().run();
        Thread progress = new Thread(() -> queue.progress(0.5f));
        Thread submission = new Thread(() -> {
            queue.submit(new String[]{"second"}, 1, new RecordingListener());
            submitted.countDown();
        });
        try {
            progress.start();
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            submission.start();
            assertTrue(submitted.await(2, TimeUnit.SECONDS));
        } finally {
            release.countDown();
            progress.join(5000);
            submission.join(5000);
        }
    }

    /**
     * 记录终态次数和进度值的轻量监听器，各用例可覆盖回调以模拟重入或异常。
     */
    private static class RecordingListener implements OnEditorListener {
        final List<Float> progress = new ArrayList<>();
        int successes;
        int failures;
        @Override public void onProgress(float value) { progress.add(value); }
        @Override public void onSuccess() { successes++; }
        @Override public void onFailure() { failures++; }
    }
}
