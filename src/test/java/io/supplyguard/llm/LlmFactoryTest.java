package io.supplyguard.llm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.supplyguard.core.AppConfig;
import io.supplyguard.core.ConfigException;
import io.supplyguard.core.HttpTransport;
import io.supplyguard.core.Reachability;
import io.supplyguard.core.Secrets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * T6.9, NFR-8. Swapping the provider is a configuration change only. Partitions. provider: gemini,
 * ollama, mock; key: present, missing; fallback: none, same as provider, different.
 */
@Tag("blackbox")
class LlmFactoryTest {
    private static final AssessmentRequest REQUEST =
            new AssessmentRequest(
                    "F", "pyyaml", "", Set.of("load"), Map.of("a.py", "yaml.load(x)\n"));

    private static AppConfig.Llm llm(String provider, String fallback) {
        return new AppConfig.Llm(provider, "", 50, 5, fallback);
    }

    @Test
    void t69_eachProviderIsChosenByConfigurationAlone() {
        List<String> hosts = new ArrayList<>();
        HttpTransport transport =
                r -> {
                    hosts.add(r.uri().getHost());
                    throw new io.supplyguard.core.ServiceException("offline", null);
                };
        Secrets keys = new Secrets(Map.of(Secrets.GEMINI_API_KEY, "k"));
        Clock clock = Clock.systemUTC();

        GuardedLlmClient mock = LlmFactory.create(llm("mock", ""), keys, transport, clock);
        assertEquals(Reachability.REACHABLE, mock.assess(REQUEST).reachability());
        assertTrue(hosts.isEmpty());

        LlmFactory.create(llm("gemini", ""), keys, transport, clock).assess(REQUEST);
        assertEquals(List.of("generativelanguage.googleapis.com"), hosts);

        hosts.clear();
        LlmFactory.create(llm("ollama", ""), keys, transport, clock).assess(REQUEST);
        assertEquals(List.of("localhost"), hosts);

        hosts.clear();
        LlmFactory.create(llm("gemini", "ollama"), keys, transport, clock).assess(REQUEST);
        assertEquals(List.of("generativelanguage.googleapis.com", "localhost"), hosts);
    }

    @Test
    void t69_geminiWithoutKeyIsAConfigurationError() {
        ConfigException e =
                assertThrows(
                        ConfigException.class,
                        () ->
                                LlmFactory.create(
                                        llm("gemini", ""),
                                        new Secrets(Map.of()),
                                        r -> null,
                                        Clock.systemUTC()));
        assertTrue(e.getMessage().contains(Secrets.GEMINI_API_KEY));
    }

    @Test
    void t69_unknownProviderIsRejected() {
        assertThrows(
                ConfigException.class,
                () ->
                        LlmFactory.create(
                                llm("gpt", ""),
                                new Secrets(Map.of()),
                                r -> null,
                                Clock.systemUTC()));
        assertInstanceOf(
                GuardedLlmClient.class,
                LlmFactory.create(
                        llm("mock", "mock"), new Secrets(Map.of()), r -> null, Clock.systemUTC()));
    }
}
