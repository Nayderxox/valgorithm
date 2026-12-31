package dev.valgorithm;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class ValgorithmApplication {

    public static void main(String[] args) throws IOException {
        ensureDataDirectory();
        SpringApplication.run(ValgorithmApplication.class, args);
    }

    static void ensureDataDirectory() throws IOException {
        Files.createDirectories(Path.of("data"));
    }
}
