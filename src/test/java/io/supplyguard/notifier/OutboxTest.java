package io.supplyguard.notifier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.supplyguard.core.Channel;
import io.supplyguard.core.ServiceException;
import io.supplyguard.core.Severity;
import io.supplyguard.store.Database;
import io.supplyguard.store.Outbox;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * T8.3, T8.4, NFR-5. Alerts are stored first and delivered later, so a chat outage never stops the
 * pipeline. Partitions. message: new, repeated key; delivery: succeeds, fails then succeeds,
 * channel without a deliverer, alone and ahead of a channel with one; time: before and after the
 * retry time.
 */
@Tag("blackbox")
public class OutboxTest {
    @TempDir Path dir;

    /** A clock tests move by hand. */
    public static final class TestClock extends Clock {
        /** The time the clock shows; worker threads read it. */
        public volatile Instant now = Instant.parse("2026-12-11T10:00:00Z");

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private static Message msg(String key) {
        return new Message(key, Severity.HIGH, "subject " + key, "body");
    }

    @Test
    void t83_sameAlertIsQueuedOnce() {
        TestClock clock = new TestClock();
        try (Database db = Database.open(dir.resolve("o.db"), clock)) {
            Outbox box = new Outbox(db);
            OutboxNotifier n = new OutboxNotifier(box);
            n.send(Channel.SLACK, msg("a"));
            n.send(Channel.SLACK, msg("a"));
            n.send(Channel.GITHUB, msg("a"));
            List<String> slack = new ArrayList<>();
            List<String> github = new ArrayList<>();
            OutboxDispatcher d =
                    new OutboxDispatcher(
                            box,
                            Map.of(
                                    Channel.SLACK, (c, m) -> slack.add(m.dedupKey()),
                                    Channel.GITHUB, (c, m) -> github.add(m.dedupKey())),
                            clock);
            assertEquals(2, d.deliverDue());
            assertEquals(0, d.deliverDue());
            assertEquals(List.of("a"), slack);
            assertEquals(List.of("a"), github);
            n.send(Channel.SLACK, msg("a"));
            assertEquals(0, d.deliverDue());
        }
    }

    @Test
    void t84_chatOutageIsRetriedLaterAndOthersStillGo() {
        TestClock clock = new TestClock();
        try (Database db = Database.open(dir.resolve("p.db"), clock)) {
            Outbox box = new Outbox(db);
            OutboxNotifier n = new OutboxNotifier(box);
            n.send(Channel.SLACK, msg("s"));
            n.send(Channel.GITHUB, msg("g"));
            List<String> delivered = new ArrayList<>();
            boolean[] slackUp = {false};
            OutboxDispatcher d =
                    new OutboxDispatcher(
                            box,
                            Map.of(
                                    Channel.SLACK,
                                    (c, m) -> {
                                        if (!slackUp[0]) {
                                            throw new ServiceException("Slack is down", null);
                                        }
                                        delivered.add(m.dedupKey());
                                    },
                                    Channel.GITHUB,
                                    (c, m) -> delivered.add(m.dedupKey())),
                            clock);
            assertEquals(1, d.deliverDue());
            assertEquals(List.of("g"), delivered);
            assertEquals(1, box.pendingCount());
            slackUp[0] = true;
            assertEquals(0, d.deliverDue());
            clock.now = clock.now.plus(Duration.ofMinutes(2));
            assertEquals(1, d.deliverDue());
            assertEquals(List.of("g", "s"), delivered);
            assertEquals(0, box.pendingCount());
        }
    }

    @Test
    void nfr5_channelWithoutDelivererStaysPending() {
        TestClock clock = new TestClock();
        try (Database db = Database.open(dir.resolve("q.db"), clock)) {
            Outbox box = new Outbox(db);
            new OutboxNotifier(box).send(Channel.SLACK, msg("x"));
            assertEquals(0, new OutboxDispatcher(box, Map.of(), clock).deliverDue());
            assertEquals(1, box.pendingCount());
            assertTrue(box.due(Set.of(), 10).isEmpty());
            assertFalse(box.due(Set.of(Channel.SLACK), 10).isEmpty());
            assertTrue(box.due(Set.of(Channel.SLACK), 10).get(0).message().subject().contains("x"));
        }
    }

    @Test
    void bug6_aChannelWithoutADelivererDoesNotBlockTheOthers() {
        TestClock clock = new TestClock();
        try (Database db = Database.open(dir.resolve("b6.db"), clock)) {
            Outbox box = new Outbox(db);
            OutboxNotifier n = new OutboxNotifier(box);
            for (int i = 0; i < 100; i++) {
                n.send(Channel.GITHUB, msg("g" + i));
            }
            n.send(Channel.SLACK, msg("s"));
            List<String> slack = new ArrayList<>();
            OutboxDispatcher d =
                    new OutboxDispatcher(
                            box, Map.of(Channel.SLACK, (c, m) -> slack.add(m.dedupKey())), clock);
            assertEquals(1, d.deliverDue());
            assertEquals(List.of("s"), slack);
            assertEquals(100, box.pendingCount(), "GitHub messages wait for a deliverer");
        }
    }
}
