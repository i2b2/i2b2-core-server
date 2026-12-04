package edu.harvard.i2b2.crc.ejb;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.Test;

import edu.harvard.i2b2.crc.dao.setfinder.CRCTimeOutException;

public class ProcessQueueTest {
    @Test
    public void clientDeadlineReturnsRunningWhileTimedOutAttemptStillCleansUp() throws Exception {
        CountDownLatch cleanupStarted = new CountDownLatch(1);
        CountDownLatch releaseCleanup = new CountDownLatch(1);
        AtomicInteger handoffs = new AtomicInteger();
        ExecRunnable attempt = new ExecRunnable() {
            @Override
            public void run() {
                setJobException(new CRCTimeOutException("SQL timed out"));
                cleanupStarted.countDown();
                try {
                    releaseCleanup.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        };

        Thread worker = new Thread(() -> attempt.runWithRetryHandoff(handoffs::incrementAndGet));
        worker.start();
        try {
            assertTrue(cleanupStarted.await(5, TimeUnit.SECONDS));
            assertEquals("RUNNING", QueryManagerBeanUtil.waitForResult(attempt, worker, 1, "42")
                    .get(QueryManagerBeanUtil.QUERY_STATUS_PARAM));
            assertTrue(worker.isAlive());
            assertEquals(0, handoffs.get());
        } finally {
            releaseCleanup.countDown();
            worker.join(5000);
        }
        assertFalse(worker.isAlive());
        assertEquals(1, handoffs.get());
    }

    @Test
    public void terminalErrorDoesNotHandOff() {
        ExecRunnable attempt = new ExecRunnable() {
            @Override
            public void run() {
                setJobException(new IllegalStateException("Breakdown failed"));
                setJobErrorFlag(true);
            }
        };
        attempt.runWithRetryHandoff(() -> { throw new AssertionError("Unexpected retry"); });
    }

    @Test
    public void successDoesNotHandOff() {
        ExecRunnable attempt = new ExecRunnable() {
            @Override
            public void run() {
                setJobCompleteFlag(true);
            }
        };
        attempt.runWithRetryHandoff(() -> { throw new AssertionError("Unexpected retry"); });
    }
}
