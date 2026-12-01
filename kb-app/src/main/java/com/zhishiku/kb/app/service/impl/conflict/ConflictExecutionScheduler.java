package com.zhishiku.kb.app.service.impl.conflict;

import com.zhishiku.kb.app.config.KnowledgeConflictProperties;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongConsumer;

/** 每个检查占用一个有界执行槽；同一进程内同一检查最多调度一次。 */
@Component
public class ConflictExecutionScheduler implements AutoCloseable {
    private final ThreadPoolExecutor workers;
    private final Semaphore capacity;
    private final Set<Long> scheduledChecks = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private volatile boolean closed;

    @Autowired
    public ConflictExecutionScheduler(KnowledgeConflictProperties properties) {
        this(properties.getActiveExecutions(), properties.getQueuedExecutions());
    }

    ConflictExecutionScheduler(int active, int queued) {
        if (active < 1 || queued < 0) {
            throw new IllegalArgumentException("冲突检查执行容量无效");
        }
        workers = new ThreadPoolExecutor(active, active, 0, TimeUnit.SECONDS,
                queue(queued), Thread.ofPlatform().name("knowledge-conflict-check-", 0).factory(),
                new ThreadPoolExecutor.AbortPolicy());
        capacity = new Semaphore(Math.addExact(active, queued));
    }

    public Submission submit(long checkId, Runnable work, LongConsumer failureHandler) {
        if (checkId < 1 || work == null || failureHandler == null) {
            throw new IllegalArgumentException("冲突检查任务无效");
        }
        if (closed) {
            return Submission.CAPACITY_EXHAUSTED;
        }
        if (!scheduledChecks.add(checkId)) {
            return Submission.ALREADY_SCHEDULED;
        }
        if (!capacity.tryAcquire()) {
            scheduledChecks.remove(checkId);
            return Submission.CAPACITY_EXHAUSTED;
        }
        var task = new ScheduledWork(checkId, work, failureHandler);
        try {
            workers.execute(task);
            return Submission.ACCEPTED;
        } catch (RejectedExecutionException rejected) {
            task.releaseBeforeRun();
            return Submission.CAPACITY_EXHAUSTED;
        }
    }

    public boolean isScheduled(long checkId) {
        return scheduledChecks.contains(checkId);
    }

    int activeCount() {
        return workers.getActiveCount();
    }

    int queuedCount() {
        return workers.getQueue().size();
    }

    @PreDestroy
    @Override
    public void close() {
        closed = true;
        List<Runnable> pending = workers.shutdownNow();
        for (Runnable task : pending) {
            if (task instanceof ScheduledWork scheduled) {
                scheduled.releaseBeforeRun();
            }
        }
    }

    private static java.util.concurrent.BlockingQueue<Runnable> queue(int queued) {
        if (queued == 0) {
            return new SynchronousQueue<>();
        }
        return new ArrayBlockingQueue<>(queued);
    }

    public enum Submission {
        ACCEPTED,
        ALREADY_SCHEDULED,
        CAPACITY_EXHAUSTED
    }

    private final class ScheduledWork implements Runnable {
        private final long checkId;
        private final Runnable work;
        private final LongConsumer failureHandler;
        private final AtomicBoolean started = new AtomicBoolean();
        private final AtomicBoolean released = new AtomicBoolean();

        private ScheduledWork(long checkId, Runnable work, LongConsumer failureHandler) {
            this.checkId = checkId;
            this.work = work;
            this.failureHandler = failureHandler;
        }

        @Override
        public void run() {
            if (!started.compareAndSet(false, true)) {
                return;
            }
            try {
                work.run();
            } catch (RuntimeException failure) {
                failureHandler.accept(checkId);
            } finally {
                release();
            }
        }

        private void releaseBeforeRun() {
            if (!started.get()) {
                release();
            }
        }

        private void release() {
            if (released.compareAndSet(false, true)) {
                scheduledChecks.remove(checkId);
                capacity.release();
            }
        }
    }
}
