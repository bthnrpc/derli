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
    private final LoginGuard guard;
    private final com.derli.tenant.Tenants tenants;
    private final com.derli.mail.MailController mail;
    private final org.springframework.jdbc.core.simple.JdbcClient jdbc;
    private final TwoFactor twoFactor;
    private final Audit audit;
    private final HttpSessionSecurityContextRepository contexts = new HttpSessionSecurityContextRepository();

    /** code: iki adımlı girişi açık olan kullanıcının doğrulama kodu ya da yedek kodu. */
    public record Login(@NotBlank String username, @NotBlank String password, @Size(max = 20) String code) {}
    /** modules: anlaşmada açık olup kullanıcının da görebildiği modüller. access: alan başına yetki düzeyi. */
    /** features: açık uygulama içi özellikler (fiyat listesi, sevk irsaliyesi gibi). */
    /** perms: özel izinler. office: paylaşılan kayıtlarla çalışır (yalnız kendi işini, mesaisini gören değildir). */
    public record Me(Long id, String username, String fullName, AppUser.Role role, java.util.Set<String> modules, java.util.Map<String, Access.Level> access, java.util.Set<String> features,
                     java.util.Set<String> perms, boolean office, String roleName, Trial trial, boolean platform, String email, String twoFactor) {}
    /** Deneme sürümündeki firma: kalan gün ve süre doldu mu (dolduysa firma yalnız okunur). */
    public record Trial(long daysLeft, boolean expired, java.time.LocalDate until) {}
    public record Forgot(@NotBlank @Size(max = 160) String user) {}
    public record Reset(@NotBlank @Size(max = 100) String token, @NotBlank @Size(min = 8, max = 72) String password) {}
    public record Email(@jakarta.validation.constraints.Email @Size(max = 160) String email) {}
    public record PasswordChange(@NotBlank String current, @NotBlank @Size(min = 8, max = 72) String next) {}

    /** SPA ilk açılışta çağırır; XSRF-TOKEN çerezi yazılır. */
    @GetMapping("/csrf")
    void csrf(CsrfToken token) {
        token.getToken();
    }

    @PostMapping("/login")
    Me login(@Valid @RequestBody Login body, HttpServletRequest req, HttpServletResponse res) {
        guard.check(body.username());
        try {
            var auth = authManager.authenticate(
                    UsernamePasswordAuthenticationToken.unauthenticated(body.username().trim(), body.password()));
            long userId = users.findByUsername(auth.getName()).orElseThrow().getId();
            boolean second = twoFactor.on(userId);
            if (second) {
                // Şifre doğru ama ikinci adım eksik: oturum açılmaz, ekran kodu sorar (428). Hatalı kod hatalı şifre gibi sayılır
                if (body.code() == null || body.code().isBlank()) throw new ApiException(HttpStatus.PRECONDITION_REQUIRED, "Doğrulama kodunu yazın");
                if (!twoFactor.accept(userId, body.code())) {
                    guard.failed(body.username());
                    audit.logAs(body.username(), "Hatalı giriş", "Doğrulama kodu hatalı");
                    throw new ApiException(HttpStatus.UNAUTHORIZED, "Doğrulama kodu hatalı");
                }
            }
            if (req.getSession(false) != null) req.changeSessionId(); // session fixation önlemi
            var ctx = SecurityContextHolder.createEmptyContext();
            ctx.setAuthentication(auth);
            SecurityContextHolder.setContext(ctx);
            contexts.saveContext(ctx, req, res);
            guard.succeeded(body.username());
            twoFactor.mark(userId);
            tenants.seen();
            audit.logAs(auth.getName(), "Giriş", second ? "İki adımlı" : null);
            return me();
        } catch (AuthenticationException e) {
            guard.failed(body.username());
            audit.logAs(body.username(), "Hatalı giriş", "Şifre hatalı ya da kullanıcı yok");
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Kullanıcı adı veya şifre hatalı");
        }
    }

    @PostMapping("/logout")
    void logout(HttpServletRequest req) {
        var session = req.getSession(false);
        if (session != null && SecurityContextHolder.getContext().getAuthentication() != null && SecurityContextHolder.getContext().getAuthentication().isAuthenticated()
                && !(SecurityContextHolder.getContext().getAuthentication() instanceof org.springframework.security.authentication.AnonymousAuthenticationToken)) audit.log("Çıkış", null);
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
        var state = tenants.state();
        Trial trial = state == null || state.daysLeft() == null ? null : new Trial(state.daysLeft(), state.expired(), state.trialUntil());
        return new Me(u.getId(), u.getUsername(), u.getFullName(), u.getRole(), open, levels, features.open(), grant.perms(), Access.office(grant), roles.nameOf(u), trial,
                tenants.enabled() && com.derli.tenant.Tenants.current() == null, u.getEmail(), TwoFactor.pending() ? "MUST" : twoFactor.on(u.getId()) ? "ON" : "OFF");
    }

    @PostMapping("/password")
    void changePassword(@Valid @RequestBody PasswordChange body) {
        AppUser u = currentUser.get();
        if (!encoder.matches(body.current(), u.getPasswordHash())) throw ApiException.rule("Mevcut şifre hatalı");
        u.setPasswordHash(encoder.encode(body.next()));
        users.save(u);
        audit.log("Güvenlik", "Şifre değiştirildi");
    }

    /** Kullanıcı kendi e-postasını yazar; şifre sıfırlama bağlantısı buraya gider. */
    @PutMapping("/email")
    Me email(@Valid @RequestBody Email body) {
        AppUser u = currentUser.get();
        u.setEmail(body.email() == null || body.email().isBlank() ? null : body.email().trim().toLowerCase(java.util.Locale.ROOT));
        users.save(u);
        return me();
    }

    private static String hash(String token) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(token.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Şifremi unuttum: kullanıcı adı ya da e-posta yazılır. Hesap bulunsa da bulunmasa da aynı cevap döner (kimin kayıtlı olduğu sızmasın).
     * Bulunursa kayıtlı e-postaya bir saat geçerli, tek kullanımlık bağlantı gider. Bir hesap için saatte en çok üç bağlantı üretilir.
     */
    @PostMapping("/forgot")
    void forgot(@Valid @RequestBody Forgot body) {
        String who = body.user().trim();
        var found = jdbc.sql("select id, email, full_name from app_user where active and email is not null and (lower(username) = lower(:w) or lower(email) = lower(:w)) order by id limit 1").param("w", who)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getString(3)}).optional();
        if (found.isEmpty()) return;
        long userId = (Long) found.get()[0];
        if (jdbc.sql("select count(*) from password_reset where user_id = :u and created_at > now() - interval '1 hour'").param("u", userId).query(Long.class).single() >= 3) return;
        byte[] raw = new byte[24];
        new java.security.SecureRandom().nextBytes(raw);
        String token = java.util.HexFormat.of().formatHex(raw);
        jdbc.sql("insert into password_reset (user_id, token_hash, expires_at) values (:u, :h, now() + interval '1 hour')").param("u", userId).param("h", hash(token)).update();
        String link = org.springframework.web.servlet.support.ServletUriComponentsBuilder.fromCurrentContextPath().path("/sifre-sifirla/" + token).build().toUriString();
        // Firma kendi e-posta hesabını girdiyse oradan, girmediyse platformun hesabından gider
        String text = "Merhaba " + found.get()[2] + ",\n\nDerlip şifrenizi yenilemek için aşağıdaki bağlantıya tıklayın. Bağlantı bir saat geçerlidir ve bir kez kullanılır.\n\n" + link
                + "\n\nBu isteği siz yapmadıysanız bu iletiyi dikkate almayın; şifreniz değişmez.";
        if (!mail.trySend((String) found.get()[1], "Derlip şifre yenileme", text)) mail.sendFromPlatform((String) found.get()[1], "Derlip şifre yenileme", text);
    }

    @PostMapping("/reset")
    void reset(@Valid @RequestBody Reset body) {
        Long userId = jdbc.sql("select user_id from password_reset where token_hash = :h and used_at is null and expires_at > now()").param("h", hash(body.token())).query(Long.class).optional()
                .orElseThrow(() -> ApiException.rule("Bu bağlantı geçersiz ya da süresi dolmuş. Yeniden isteyin"));
        AppUser u = users.findById(userId).filter(AppUser::isActive).orElseThrow(() -> ApiException.rule("Bu hesap kullanılamıyor"));
        u.setPasswordHash(encoder.encode(body.password()));
        users.save(u);
        audit.logAs(u.getUsername(), "Güvenlik", "Şifre e-postadaki bağlantıyla yenilendi");
        // Bu kullanıcının bekleyen bütün bağlantıları geçersiz olur
        jdbc.sql("update password_reset set used_at = now() where user_id = :u and used_at is null").param("u", userId).update();
    }
}
