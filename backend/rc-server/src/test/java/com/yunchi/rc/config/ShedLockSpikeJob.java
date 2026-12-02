package com.yunchi.rc.config;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

@Component
public class ShedLockSpikeJob {

    private final AtomicInteger executions = new AtomicInteger();
    private final CountDownLatch firstEntry = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);

    @Scheduled(cron = "0 0 0 1 1 *")
    @SchedulerLock(name = "w1-compatibility-spike", lockAtMostFor = "PT30S")
    public void run() {
        executions.incrementAndGet();
        firstEntry.countDown();
        try {
            if (!release.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Spike lock task timed out waiting for release");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Spike lock task was interrupted", e);
        }
    }

    public boolean awaitFirstEntry(Duration timeout) throws InterruptedException {
        return firstEntry.await(timeout.toMillis(), TimeUnit.MILLISECONDS);
    }

    public void releaseFirstCall() {
        release.countDown();
    }

    public int executionCount() {
        return executions.get();
    }
}
