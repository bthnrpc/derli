package com.derli.tenant;

import com.derli.common.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Yeni firma kaydı; yalnızca çok firmalı kullanım açıkken ve ana alan adında çalışır. Girişsiz çağrılır.
 * Kayıt kodu ayarlanmışsa kodu bilen kaydolabilir; internete açık kurulumda kodsuz bırakılmamalıdır.
 */
@RestController
@RequestMapping("/api/signup")
@RequiredArgsConstructor
public class SignupController {
    private final Tenants tenants;
    private final PasswordEncoder encoder;
    @Value("${derli.tenancy.signup-code}") private String code;

    /** open: bu adreste kayıt yapılabilir. domain: firmaların adresinin sonu. */
    public record Info(boolean open, String domain, boolean needsCode) {}
    public record Input(@NotBlank @Size(max = 200) String company, @NotBlank @Pattern(regexp = "[a-z][a-z0-9-]{2,39}") String slug, @NotBlank @Size(max = 120) String fullName,
                        @NotBlank @Pattern(regexp = "[a-z0-9._-]{3,60}") String username, @NotBlank @Size(min = 8, max = 72) String password, @Size(max = 100) String code) {}
    public record Created(String slug, String host) {}

    @GetMapping("/info")
    Info info() {
        return new Info(tenants.enabled() && Tenants.current() == null, tenants.domain(), !code.isBlank());
    }

    @PostMapping
    Created create(@Valid @RequestBody Input in) {
        if (!tenants.enabled() || Tenants.current() != null) throw ApiException.notFound("Sayfa");
        if (!code.isBlank() && !code.equals(in.code())) throw ApiException.rule("Kayıt kodu hatalı");
        tenants.create(in.slug(), in.company().trim(), in.username(), in.fullName().trim(), encoder.encode(in.password()));
        return new Created(in.slug(), in.slug() + "." + tenants.domain());
    }
}
