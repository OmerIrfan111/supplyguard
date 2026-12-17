package io.supplyguard.quality;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The program is always started with assertions on, so checkRep runs outside the tests too.
 * Partitions. place: start script, soak and reset scripts, container, hints on the dashboard,
 * README.
 */
@Tag("blackbox")
class AssertionsOnTest {
    @Test
    void bug18_everyCommandThatStartsTheProgramTurnsAssertionsOn() throws IOException {
        List<Path> files = new ArrayList<>();
        try (Stream<Path> scripts = Files.list(Path.of("scripts"))) {
            scripts.forEach(files::add);
        }
        files.add(Path.of("Dockerfile"));
        files.add(Path.of("README.md"));
        files.add(Path.of("src/main/resources/dashboard/app.js"));
        List<String> missing = new ArrayList<>();
        int starts = 0;
        for (Path file : files) {
            for (String line : Files.readAllLines(file)) {
                if (line.contains("-jar")) {
                    starts++;
                    if (!line.contains("-ea")) {
                        missing.add(file.getFileName() + ": " + line.strip());
                    }
                }
            }
        }
        assertTrue(starts >= 10, "the files no longer start the program as expected");
        assertEquals(List.of(), missing);
    }
}
