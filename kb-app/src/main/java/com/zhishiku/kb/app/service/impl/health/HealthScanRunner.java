package com.zhishiku.kb.app.service.impl.health;

import com.zhishiku.kb.app.config.HealthScanProperties;
import com.zhishiku.kb.app.domain.dto.health.HealthScanRows;
import com.zhishiku.kb.app.mapper.health.HealthScanMapper;
import com.zhishiku.kb.app.service.health.HealthScanTaskProcessor;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** 从数据库租约恢复任务，并通过独立固定线程数和有界队列执行扫描。 */
@Service
public class HealthScanRunner {
    private static final Logger LOG = LoggerFactory.getLogger(HealthScanRunner.class);
    private final HealthScanProperties properties;
    private final HealthScanMapper mapper;
    private final HealthScanTaskProcessor processor;
    private final HealthScanExecutionTransactions execution;
    private final UUID owner = UUID.randomUUID();
    private final ThreadPoolExecutor workers;

    public HealthScanRunner(HealthScanProperties properties, HealthScanMapper mapper,
                            HealthScanTaskProcessor processor, HealthScanExecutionTransactions execution) {
        this.properties = properties;
        this.mapper = mapper;
        this.processor = processor;
        this.execution = execution;
        this.workers = new ThreadPoolExecutor(properties.executorWorkers(), properties.executorWorkers(),
                0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(properties.executorQueueCapacity()),
                Thread.ofPlatform().name("health-scan-", 0).factory(), new ThreadPoolExecutor.AbortPolicy());
    }

    @Scheduled(fixedDelayString = "${kb.health.scan.poll-delay-ms:1000}")
    public void recoverAndDispatch() {
        try {
            mapper.expireDeadlineTasks();
            mapper.deleteTerminalSources();
            dispatchOne();
        } catch (RuntimeException unavailable) {
            LOG.warn("健康扫描恢复暂不可用 category=UNAVAILABLE");
        }
    }

    void dispatchOne() {
        int capacity = workers.getMaximumPoolSize() + workers.getQueue().size()
                + workers.getQueue().remainingCapacity();
        if (workers.getActiveCount() + workers.getQueue().size() >= capacity) {
            return;
        }
        HealthScanRows.Task task = mapper.claimNext(owner, properties.leaseSeconds());
        if (task == null) {
            return;
        }
        try {
            workers.execute(() -> execute(task));
        } catch (RejectedExecutionException full) {
            execution.release(task, owner);
        }
    }

    private void execute(HealthScanRows.Task task) {
        try {
            var candidates = processor.process(task,
                    () -> execution.renew(task, owner, properties.leaseSeconds()));
            execution.succeed(task, owner, candidates);
        } catch (RuntimeException unavailable) {
            try {
                execution.fail(task, owner);
            } catch (RuntimeException persistenceUnavailable) {
                LOG.warn("健康扫描失败状态待恢复 category=UNAVAILABLE");
            }
        }
    }

    @PreDestroy
    public void close() {
        workers.shutdownNow();
    }
}
