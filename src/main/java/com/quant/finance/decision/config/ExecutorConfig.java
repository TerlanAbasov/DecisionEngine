package com.quant.finance.decision.config;

import com.quant.finance.decision.auth.UserLoggingFilter;
import io.micrometer.context.ContextExecutorService;
import io.micrometer.context.ContextRegistry;
import io.micrometer.context.ContextSnapshotFactory;
import io.micrometer.context.integration.Slf4jThreadLocalAccessor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Fixed pool for CPU-bound backtest work — one task per strategy, symbol, grid cell or ensemble leg.
 * Only pure compute runs here; persistence stays on the calling transaction thread. Shut down on context close.
 */
@Configuration
@RequiredArgsConstructor
@Slf4j
public class ExecutorConfig {

    public static final String BACKTEST_EXECUTOR = "backtestExecutor";
    public static final String BACKTEST_JOB_EXECUTOR = "backtestJobExecutor";

    static {
        // carry the MDC "user" (who started the work) onto the pool threads too
        ContextRegistry.getInstance()
                .registerThreadLocalAccessor(new Slf4jThreadLocalAccessor(UserLoggingFilter.MDC_KEY));
    }

    /** Captures the submitting thread's context (trace id, span, user) so pool threads log under the same trace and user. */
    private static final ContextSnapshotFactory CONTEXT_SNAPSHOTS =
            ContextSnapshotFactory.builder().build();

    private final ApplicationProperties properties;
    /** The backtest pool itself (the bean is a context-propagating wrapper), kept to resize it. */
    private volatile ThreadPoolExecutor backtestPool;

    /**
     * Runs one backtest job at a time (orchestration, transaction, persistence); the compute fans out onto {@link #BACKTEST_EXECUTOR}.
     * A second job thread would only fight the first for CPU and heap, and the job service admits a single active job anyway.
     */
    @Bean(name = BACKTEST_JOB_EXECUTOR, destroyMethod = "shutdownNow")
    public ExecutorService backtestJobExecutor() {
        ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
            Thread thread = new Thread(r, "bt-job");
            thread.setDaemon(true);
            return thread;
        });
        return ContextExecutorService.wrap(executor, CONTEXT_SNAPSHOTS);
    }

    @Bean(name = BACKTEST_EXECUTOR, destroyMethod = "shutdown")
    public ExecutorService backtestExecutor() {
        int threadCount = Math.max(1, properties.getBacktest().getThreads());
        ThreadFactory threadFactory = new ThreadFactory() {
            private final AtomicInteger seq = new AtomicInteger();

            @Override
            public Thread newThread(Runnable task) {
                Thread thread = new Thread(task, "bt-" + seq.getAndIncrement());
                thread.setDaemon(true);
                return thread;
            }
        };
        ThreadPoolExecutor executor = (ThreadPoolExecutor) Executors.newFixedThreadPool(threadCount, threadFactory);
        backtestPool = executor;
        return ContextExecutorService.wrap(executor, CONTEXT_SNAPSHOTS);
    }

    /** app_param backtest.threads changed: resize the pool; running backtests keep their threads until they finish. */
    @org.springframework.context.event.EventListener
    public void onParamChanged(com.quant.finance.decision.param.ParamChangedEvent event) {
        if (event.param() != com.quant.finance.decision.config.DecisionParam.BACKTEST_THREADS || backtestPool == null) {
            return;
        }
        int threads = Math.max(1, Integer.parseInt(event.value()));
        if (threads > backtestPool.getMaximumPoolSize()) {
            backtestPool.setMaximumPoolSize(threads);
            backtestPool.setCorePoolSize(threads);
        } else {
            backtestPool.setCorePoolSize(threads);
            backtestPool.setMaximumPoolSize(threads);
        }
        log.info("Backtest pool resized to {} threads", threads);
    }
}
