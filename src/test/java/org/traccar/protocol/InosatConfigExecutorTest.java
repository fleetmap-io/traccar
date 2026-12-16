package org.traccar.protocol;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class InosatConfigExecutorTest {

    @Test
    public void testOrderAndIsolation() throws Exception {
        InosatConfigExecutor slow = new InosatConfigExecutor();
        InosatConfigExecutor other = new InosatConfigExecutor();
        List<Integer> order = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch otherDone = new CountDownLatch(1);
        CountDownLatch slowDone = new CountDownLatch(1);

        slow.execute(() -> {
            try {
                release.await();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            order.add(0);
            throw new IllegalStateException("the next ones still run");
        });
        for (int i = 1; i < 100; i++) {
            int value = i;
            slow.execute(() -> order.add(value));
        }
        slow.execute(slowDone::countDown);
        other.execute(otherDone::countDown);

        assertTrue(otherDone.await(10, TimeUnit.SECONDS)); // while the first connection waits
        assertEquals(0, order.size());
        release.countDown();
        assertTrue(slowDone.await(10, TimeUnit.SECONDS));
        for (int i = 0; i < 100; i++) {
            assertEquals(i, (int) order.get(i));
        }
    }

}
