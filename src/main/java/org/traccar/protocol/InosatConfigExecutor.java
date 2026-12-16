package org.traccar.protocol;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Runs the work of one connection of the configuration reader ({@link InosatConfigSaver}) or of the configuration
 * sender ({@link InosatTmHandler}) in order, on threads shared by all of them: a slow SMS or query only delays its
 * own connection. Called only from the event loop of the connection.
 */
final class InosatConfigExecutor {

    private static final int THREADS = 10;

    private static final ExecutorService POOL = Executors.newFixedThreadPool(THREADS, r -> {
        Thread thread = new Thread(r, "inosat-config");
        thread.setDaemon(true);
        return thread;
    });

    private CompletableFuture<Void> last = CompletableFuture.completedFuture(null);

    /** After the previous tasks of this connection, also when one of them failed. */
    void execute(Runnable task) {
        last = last.handleAsync((result, error) -> {
            task.run();
            return null;
        }, POOL);
    }

}
