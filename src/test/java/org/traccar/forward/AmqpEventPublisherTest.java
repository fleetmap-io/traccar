package org.traccar.forward;

import org.junit.Test;
import org.traccar.config.Config;
import org.traccar.config.Keys;

import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class AmqpEventPublisherTest {

    /** Records SQS sends; fails the first {@code failures} attempts. */
    private static class TestPublisher extends AmqpEventPublisher {

        private final List<String> sent = Collections.synchronizedList(new ArrayList<>());
        private final AtomicInteger failures;
        private final CountDownLatch attempts;

        TestPublisher(Config config, int failures, int expectedAttempts) {
            super(config);
            this.failures = new AtomicInteger(failures);
            this.attempts = new CountDownLatch(expectedAttempts);
        }

        @Override
        protected void sendToSqs(String queueUrl, String body) {
            try {
                if (failures.getAndDecrement() > 0) {
                    throw new IllegalStateException("sqs down");
                }
                sent.add(queueUrl + " " + body);
            } finally {
                attempts.countDown();
            }
        }

        void await() throws InterruptedException {
            assertTrue(attempts.await(30, TimeUnit.SECONDS));
        }
    }

    private static Config config(String url) {
        Config config = new Config();
        if (url != null) {
            config.setString(Keys.FORWARD_AMQP_URL, url);
        }
        config.setString(Keys.EVENT_FORWARD_SQS_FALLBACK_URL, "fallback");
        return config;
    }

    private static String closedPort() throws Exception {
        try (ServerSocket socket = new ServerSocket(0)) {
            return "amqp://127.0.0.1:" + socket.getLocalPort(); // closed again: connections are refused at once
        }
    }

    @Test
    public void testBrokerDownGoesToSqs() throws Exception {
        TestPublisher publisher = new TestPublisher(config(closedPort()), 0, 2);
        publisher.publish("{\"a\":1}", 1, "alarm");
        // paused after the failure: the next one goes straight to SQS
        publisher.publish("{\"a\":2}", 1, "alarm");
        publisher.await();
        // SQS sends run in parallel: order is not kept
        List<String> sent = new ArrayList<>(publisher.sent);
        Collections.sort(sent);
        assertEquals(Arrays.asList("fallback {\"a\":1}", "fallback {\"a\":2}"), sent);
    }

    @Test
    public void testBadUrlDoesNotStopTraccar() throws Exception {
        for (String url : Arrays.asList(null, "", "not a url")) {
            TestPublisher publisher = new TestPublisher(config(url), 0, 1);
            publisher.publish("{}", 1, "alarm");
            publisher.await();
            assertEquals(Collections.singletonList("fallback {}"), publisher.sent);
        }
    }

    @Test
    public void testSqsRetried() throws Exception {
        TestPublisher publisher = new TestPublisher(config(closedPort()), 2, 3);
        publisher.publish("{}", 1, "alarm");
        publisher.await();
        assertEquals(Collections.singletonList("fallback {}"), publisher.sent);
    }

    @Test
    public void testBrokerAndSqsDownDropsWithoutThrowing() throws Exception {
        TestPublisher publisher = new TestPublisher(config(closedPort()), 3, 3);
        publisher.publish("{}", 1, "alarm");
        publisher.await();
        assertTrue(publisher.sent.isEmpty());
    }

    @Test
    public void testMissingFallbackDoesNotStopTraccar() throws Exception {
        Config config = new Config();
        config.setString(Keys.FORWARD_AMQP_URL, closedPort());
        TestPublisher publisher = new TestPublisher(config, 0, 0);
        publisher.publish("{}", 1, "alarm"); // logged and dropped
        Thread.sleep(500);
        assertTrue(publisher.sent.isEmpty());
    }

}
