package com.derli.work;

import com.derli.security.AppUser;
import com.derli.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Jira'dan proje aktarımı. Bağlantı bilgisi her istekte gelir, sunucuda saklanmaz ve günlüğe yazılmaz. */
@RestController
@RequestMapping("/api/jira")
@RequiredArgsConstructor
public class JiraController {
    private final JiraImport importer;
    private final CurrentUser currentUser;

    public record PreviewInput(@NotBlank @Size(max = 200) String site, @NotBlank @Size(max = 200) String email, @NotBlank @Size(max = 500) String token, @Size(max = 80) String rootType) {}
    public record ImportInput(@NotBlank @Size(max = 200) String site, @NotBlank @Size(max = 200) String email, @NotBlank @Size(max = 500) String token,
                              @NotEmpty @Size(max = 50) List<@Pattern(regexp = "[A-Za-z][A-Za-z0-9_]*(-[0-9]+)?") String> keys,
                              @Size(max = 60) String completionField, @Pattern(regexp = "FRACTION|PERCENT") String completionFormat, @Size(max = 60) String startField) {}

    /** Bağlantıyı sınar ve Jira'daki iş tiplerini, eşlenebilecek alanları döner. */
    @PostMapping("/discover")
    JiraImport.Discover discover(@Valid @RequestBody PreviewInput in) {
        return importer.discover(new JiraImport.Connection(in.site(), in.email(), in.token()));
    }

    @PostMapping("/preview")
    JiraImport.Preview preview(@Valid @RequestBody PreviewInput in) {
        return importer.preview(new JiraImport.Connection(in.site(), in.email(), in.token()), in.rootType());
    }

    /** Her kök ayrı işlemdir: biri hata verirse öncekiler kalır. */
    @PostMapping("/import")
    List<JiraImport.Result> run(@Valid @RequestBody ImportInput in) {
        AppUser me = currentUser.get();
        var conn = new JiraImport.Connection(in.site(), in.email(), in.token());
        var options = new JiraImport.Options(blank(in.completionField()), in.completionFormat() == null ? "FRACTION" : in.completionFormat(), blank(in.startField()));
        List<JiraImport.Result> out = new ArrayList<>();
        for (String key : in.keys()) out.add(importer.run(conn, key.toUpperCase(java.util.Locale.ROOT), options, me.getId(), me.getFullName()));
        return out;
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
