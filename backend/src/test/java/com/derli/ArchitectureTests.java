package com.derli;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Çekirdek ERP, sektör modülünü bilmez; sektör modülü çekirdeği kullanır. Böylece yeni sektör, çekirdeğe dokunmadan eklenir.
 * dashboard, ana ekranda ikisini bir araya getiren yer olduğu için dışarıdadır.
 */
class ArchitectureTests {
    private static final Set<String> SECTOR = Set.of("service", "device", "contract");

    @Test
    void cekirdekSektorModulunuBilmez() throws IOException {
        Path root = Path.of("src/main/java/com/derli");
        List<String> bad = new ArrayList<>();
        try (var files = Files.walk(root)) {
            for (Path f : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                String module = root.relativize(f).getName(0).toString();
                if (SECTOR.contains(module) || module.equals("dashboard")) continue;
                for (String line : Files.readAllLines(f)) for (String s : SECTOR) if (line.contains("com.derli." + s + ".")) bad.add(module + "/" + f.getFileName() + ": " + line.trim());
            }
        }
        assertThat(bad).isEmpty();
    }
}
