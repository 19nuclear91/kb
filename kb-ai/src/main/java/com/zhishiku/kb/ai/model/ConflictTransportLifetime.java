package com.zhishiku.kb.ai.model;

import java.util.concurrent.CompletionStage;
import java.util.concurrent.CompletableFuture;

/** 结果终结和专用模型连接关闭分别确认，二者均已发生时才归还执行槽。 */
public final class ConflictTransportLifetime {
    private final Runnable release;
    private boolean finished;
    private boolean sealed;
    private boolean released;
    private int connections;
    private final CompletableFuture<Void> drained = new CompletableFuture<>();

    public ConflictTransportLifetime(Runnable release) {
        this.release = release;
    }

    public synchronized boolean track(CompletionStage<Void> closed) {
        if (sealed) {
            return false;
        }
        connections++;
        closed.whenComplete((ignored, failure) -> disconnected());
        return true;
    }

    private synchronized void disconnected() {
        connections--;
        completeDrain();
        releaseIfReady();
    }

    public synchronized void finish() {
        seal();
        if (!finished) {
            finished = true;
            releaseIfReady();
        }
    }

    /** 停止接受新工作，等待已经登记的连接和额度续租实际退出。 */
    public synchronized CompletionStage<Void> seal() {
        sealed = true;
        completeDrain();
        return drained;
    }

    private void completeDrain() {
        if (sealed && connections == 0) {
            drained.complete(null);
        }
    }

    private void releaseIfReady() {
        if (finished && connections == 0 && !released) {
            released = true;
            release.run();
        }
    }
}
