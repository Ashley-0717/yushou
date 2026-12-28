package com.yushou.api.config;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** Flyway 迁移脚本版本号必须唯一：重号会导致应用启动时 migrate 失败。 */
class MigrationVersionUniqueTest {

    private static final Pattern MIGRATION = Pattern.compile("^V(\\d+)__([A-Za-z0-9_]+)\\.sql$");

    @Test
    void migrationVersionsAreUnique() throws Exception {
        URL url = getClass().getClassLoader().getResource("db/migration");
        assertThat(url).as("db/migration should be on the test classpath").isNotNull();
        Path dir = Path.of(url.toURI());

        Map<Integer, List<String>> byVersion = new TreeMap<>();
        try (Stream<Path> files = Files.list(dir)) {
            for (Path file : files.toList()) {
                String name = file.getFileName().toString();
                Matcher m = MIGRATION.matcher(name);
                if (m.matches()) {
                    byVersion.computeIfAbsent(Integer.parseInt(m.group(1)), k -> new ArrayList<>()).add(name);
                }
            }
        }

        assertThat(byVersion).isNotEmpty();
        List<String> duplicates = byVersion.entrySet().stream()
                .filter(e -> e.getValue().size() > 1)
                .map(e -> "V" + e.getKey() + " -> " + e.getValue())
                .toList();
        assertThat(duplicates).as("duplicate Flyway migration versions").isEmpty();
    }
}
