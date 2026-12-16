package org.traccar.protocol;

import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.traccar.Context;
import org.traccar.NetworkMessage;
import org.traccar.config.Keys;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.JedisPoolConfig;
import redis.clients.jedis.JedisPubSub;

import java.net.URI;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Commands for Inosat units, kept in Redis like the old Receiver did: the web app writes the command bytes as hex
 * ("AA-BB-...") in the "commands" hash, field = IMEI, and publishes the IMEI on the "commands" channel.
 *
 * A command is sent when it is published and the unit is connected, and after every end of route acknowledge;
 * then it is deleted from the hash and "delete" is published so the other receivers refresh too.
 * Commands starting with 99 open a tunnel to a tachograph download server, see InosatTachoTunnel; they are only
 * started after an end of route, when the unit is waiting.
 */
public final class InosatCommands {

    private static final Logger LOGGER = LoggerFactory.getLogger(InosatCommands.class);

    private static final String KEY = "commands";
    private static final String DELETE = "delete";
    private static final String TACHO_PREFIX = "99";
    private static final long RECONNECT_DELAY = 10_000;

    private static boolean started;
    private static volatile InosatCommands instance;

    private final JedisPool pool;
    /** Redis calls block, so they and the sends run here, one at a time, never on the Netty threads. */
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "inosat-commands");
        thread.setDaemon(true);
        return thread;
    });
    private final Map<String, Unit> units = new ConcurrentHashMap<>();
    private volatile Map<String, String> commands = Collections.emptyMap();

    private static final class Unit {
        private final Channel channel;
        private final boolean open;

        private Unit(Channel channel, boolean open) {
            this.channel = channel;
            this.open = open;
        }
    }

    private InosatCommands(URI uri) {
        // check each pooled connection before use: after Redis restarts or moves, idle connections are dead and the
        // first refresh/delete on them would fail (commands published meanwhile missed, or a sent one not deleted)
        JedisPoolConfig poolConfig = new JedisPoolConfig();
        poolConfig.setTestOnBorrow(true);
        pool = new JedisPool(poolConfig, uri);
        Thread subscriber = new Thread(() -> subscribe(uri), "inosat-commands-subscriber");
        subscriber.setDaemon(true);
        subscriber.start();
    }

    /**
     * Starts the commands once, for all the Inosat protocols. Without a valid inosat.redis there are no commands,
     * the protocols still work.
     */
    public static synchronized void start() {
        if (started) {
            return;
        }
        started = true;
        String url = Context.getConfig().getString(Keys.INOSAT_REDIS);
        if (url == null || url.isEmpty()) {
            LOGGER.error("Inosat commands are off: {} is not set", "inosat.redis");
            return;
        }
        try {
            instance = new InosatCommands(URI.create(url));
        } catch (RuntimeException e) {
            LOGGER.error("Inosat commands are off: invalid {}: {}", "inosat.redis", e.getClass().getName());
        }
    }

    /** Null when commands are off. */
    public static InosatCommands getInstance() {
        return instance;
    }

    /** Remembers the connection of a unit, until it closes. */
    public void register(String imei, Channel channel, boolean open) {
        Unit unit = new Unit(channel, open);
        Unit previous = units.put(imei, unit);
        if (previous == null || previous.channel != channel) {
            channel.closeFuture().addListener(future -> units.remove(imei, unit));
        }
    }

    /** Sends the pending command of a unit, if any; plotReceived means right after an end of route. */
    public void trySend(String imei, boolean plotReceived) {
        executor.execute(() -> send(imei, plotReceived));
    }

    /** Queues a command, as alblambda commands/send: "AA-BB-..." in the hash, then the IMEI on the channel. */
    public void publish(String imei, String command) {
        try (Jedis jedis = pool.getResource()) {
            jedis.hset(KEY, imei, command);
            jedis.publish(KEY, imei);
        }
    }

    private void send(String imei, boolean plotReceived) {
        try {
            String command = commands.get(imei);
            Unit unit = units.get(imei);
            if (command == null || command.isEmpty() || unit == null || !unit.channel.isActive()) {
                return;
            }
            byte[] bytes = hexToBytes(command);
            if (command.startsWith(TACHO_PREFIX)) {
                if (!plotReceived) {
                    LOGGER.info("Inosat tacho command waits for the end of route: unit {}", imei);
                    return;
                }
                LOGGER.info("Inosat tacho command: unit {} {}", imei, command);
                delete(imei);
                InosatTachoTunnel.open(unit.channel, bytes, unit.open);
                return;
            }
            LOGGER.info("Inosat command sent: unit {} {}", imei, command);
            unit.channel.writeAndFlush(
                    new NetworkMessage(Unpooled.wrappedBuffer(bytes), unit.channel.remoteAddress()));
            delete(imei);
        } catch (RuntimeException e) {
            LOGGER.error("Inosat command failed: unit {}", imei, e);
        }
    }

    private void delete(String imei) {
        Map<String, String> updated = new ConcurrentHashMap<>(commands);
        updated.remove(imei);
        commands = updated;
        try (Jedis jedis = pool.getResource()) {
            jedis.hdel(KEY, imei);
            jedis.publish(KEY, DELETE);
        }
    }

    private void refresh() {
        try (Jedis jedis = pool.getResource()) {
            commands = jedis.hgetAll(KEY);
        } catch (RuntimeException e) {
            LOGGER.error("Inosat commands refresh failed: {}", e.toString());
        }
    }

    private void subscribe(URI uri) {
        JedisPubSub listener = new JedisPubSub() {
            @Override
            public void onSubscribe(String channel, int subscribedChannels) {
                // also after a reconnect, commands published meanwhile were missed
                executor.execute(InosatCommands.this::refresh);
            }

            @Override
            public void onMessage(String channel, String message) {
                executor.execute(() -> {
                    refresh();
                    if (!DELETE.equals(message)) {
                        send(message, false);
                    }
                });
            }
        };
        while (true) {
            try (Jedis jedis = new Jedis(uri)) {
                jedis.subscribe(listener, KEY);
            } catch (RuntimeException e) {
                LOGGER.error("Inosat commands subscription lost, retrying: {}", e.toString());
            }
            try {
                Thread.sleep(RECONNECT_DELAY);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    /** "AA-BB-CC" or "AABBCC" to bytes. */
    static byte[] hexToBytes(String hex) {
        String value = hex.replace("-", "");
        if (value.length() % 2 != 0) {
            throw new IllegalArgumentException("Odd hex length");
        }
        byte[] result = new byte[value.length() / 2];
        for (int i = 0; i < result.length; i++) {
            result[i] = (byte) Integer.parseInt(value.substring(i * 2, i * 2 + 2), 16);
        }
        return result;
    }

}
