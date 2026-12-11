package com.github.catvod.utils;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** TVBox Task 兼容实现：提交到共享守护线程池。 */
public final class Task {

    private static final ExecutorService EXEC = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "catvod-task");
        t.setDaemon(true);
        return t;
    });

    private Task() {
    }

    public static Future<?> submit(Runnable runnable) {
        return EXEC.submit(runnable == null ? () -> {
        } : runnable);
    }
}
