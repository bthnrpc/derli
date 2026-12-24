package com.derli.security;

import com.derli.common.ApiException;
import com.derli.settings.Modules;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {
    private final AuthenticationManager authManager;
    private final CurrentUser currentUser;
    private final AppUserRepository users;
    private final PasswordEncoder encoder;
    private final Modules modules;
    private final com.derli.settings.Features features;
    private final Access access;
    private final RoleController roles;
    private final HttpSessionSecurityContextRepository contexts = new HttpSessionSecurityContextRepository();

    public record Login(@NotBlank String username, @NotBlank String password) {}
    /** modules: anlaşmada açık olup kullanıcının da görebildiği modüller. access: alan başına yetki düzeyi. */
    /** features: açık uygulama içi özellikler (fiyat listesi, sevk irsaliyesi gibi). */
    /** perms: özel izinler. office: paylaşılan kayıtlarla çalışır (yalnız kendi işini, mesaisini gören değildir). */
    public record Me(Long id, String username, String fullName, AppUser.Role role, java.util.Set<String> modules, java.util.Map<String, Access.Level> access, java.util.Set<String> features,
                     java.util.Set<String> perms, boolean office, String roleName) {}
    public record PasswordChange(@NotBlank String current, @NotBlank @Size(min = 8, max = 72) String next) {}

    /** SPA ilk açılışta çağırır; XSRF-TOKEN çerezi yazılır. */
    @GetMapping("/csrf")
    void csrf(CsrfToken token) {
        token.getToken();
    }

    @PostMapping("/login")
    Me login(@Valid @RequestBody Login body, HttpServletRequest req, HttpServletResponse res) {
        try {
            var auth = authManager.authenticate(
                    UsernamePasswordAuthenticationToken.unauthenticated(body.username().trim(), body.password()));
            if (req.getSession(false) != null) req.changeSessionId(); // session fixation önlemi
            var ctx = SecurityContextHolder.createEmptyContext();
            ctx.setAuthentication(auth);
            SecurityContextHolder.setContext(ctx);
            contexts.saveContext(ctx, req, res);
            return me();
        } catch (AuthenticationException e) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Kullanıcı adı veya şifre hatalı");
        }
    }

    @PostMapping("/logout")
    void logout(HttpServletRequest req) {
        var session = req.getSession(false);
        if (session != null) session.invalidate();
        SecurityContextHolder.clearContext();
    }

    @GetMapping("/me")
    Me me() {
        AppUser u = currentUser.get();
        var grant = access.grant(u);
        var levels = grant.levels();
        var open = new java.util.LinkedHashSet<>(modules.open());
        // Modül anahtarı yetki bölümüyle aynıdır (insan kaynakları dışında); bölümü göremeyen kullanıcıya modül de görünmez
        open.removeIf(m -> levels.get(Access.areaOf(m)) == Access.Level.NONE);
        return new Me(u.getId(), u.getUsername(), u.getFullName(), u.getRole(), open, levels, features.open(), grant.perms(), Access.office(grant), roles.nameOf(u));
    }

    @PostMapping("/password")
    void changePassword(@Valid @RequestBody PasswordChange body) {
        AppUser u = currentUser.get();
        if (!encoder.matches(body.current(), u.getPasswordHash())) throw ApiException.rule("Mevcut şifre hatalı");
        u.setPasswordHash(encoder.encode(body.next()));
        users.save(u);
    }
}
