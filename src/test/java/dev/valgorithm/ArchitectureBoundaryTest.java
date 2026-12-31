package dev.valgorithm;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class ArchitectureBoundaryTest {

    private static final List<String> FORBIDDEN_PREFIXES = List.of(
        "import org.springframework.",
        "import java.sql.",
        "import javax.sql."
    );

    @Test
    void domainAndEngineMustHaveZeroSpringOrSqlImports() throws IOException {
        List<Path> roots = List.of(
            Path.of("src", "main", "java", "dev", "valgorithm", "domain"),
            Path.of("src", "main", "java", "dev", "valgorithm", "engine")
        );
        List<String> violations = new ArrayList<>();
        for (Path root : roots) {
            if (!Files.exists(root)) {
                continue;
            }
            try (Stream<Path> files = Files.walk(root)) {
                files.filter(p -> p.toString().endsWith(".java"))
                    .forEach(p -> checkFile(p, violations));
            }
        }
        assertTrue(violations.isEmpty(),
            () -> "Hexagonal boundary violations:\n" + String.join("\n", violations));
    }

    @Test
    void ensureDataDirectoryCreatesDirectory() throws IOException {
        ValgorithmApplication app = new ValgorithmApplication();
        assertNotNull(app);
        ValgorithmApplication.ensureDataDirectory();
        assertTrue(Files.isDirectory(Path.of("data")));
    }

    private static void checkFile(Path file, List<String> violations) {
        try {
            List<String> lines = Files.readAllLines(file);
            for (int i = 0; i < lines.size(); i++) {
                String trimmed = lines.get(i).trim();
                for (String forbidden : FORBIDDEN_PREFIXES) {
                    if (trimmed.startsWith(forbidden)) {
                        violations.add(file + ":" + (i + 1) + " -> " + trimmed);
                    }
                }
            }
        } catch (IOException ex) {
            violations.add(file + " -> failed to read: " + ex.getMessage());
        }
    }
}
