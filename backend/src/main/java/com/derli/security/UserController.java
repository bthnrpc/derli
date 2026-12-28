package com.derli.security;

import com.derli.common.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/users")
@RequiredArgsConstructor
public class UserController {
    private final AppUserRepository users;
    private final CurrentUser currentUser;
    private final PasswordEncoder encoder;
    private final org.springframework.jdbc.core.simple.JdbcClient jdbc;
    private final com.derli.tenant.Tenants tenants;

    public record UserDto(Long id, String username, String fullName, AppUser.Role role, boolean active, Long roleId, String roleName, List<Long> branchIds, String email) {}

    private record RoleRow(Long id, String name, String kind, boolean builtIn) {
        AppUser.Role role() { return kind.equals("ADMIN") ? AppUser.Role.ADMIN : AppUser.Role.USER; }
    }

    private List<RoleRow> roles() {
        return jdbc.sql("select id, name, kind, built_in from access_role").query(RoleRow.class).list();
    }

    private UserDto dto(AppUser u, List<RoleRow> roles) {
        // Yalnızca ilk yöneticinin rolü boş olabilir; rolü olmayan başka kullanıcının yetkisi yoktur
        RoleRow r = roles.stream().filter(x -> u.getAccessRoleId() == null ? u.getRole() == AppUser.Role.ADMIN && x.role() == AppUser.Role.ADMIN : x.id().equals(u.getAccessRoleId())).findFirst().orElse(null);
        return new UserDto(u.getId(), u.getUsername(), u.getFullName(), u.getRole(), u.isActive(), r == null ? null : r.id(), r == null ? "Rol verilmemiş" : r.name(),
                jdbc.sql("select branch_id from app_user_branch where user_id = :u order by branch_id").param("u", u.getId()).query(Long.class).list(), u.getEmail());
    }
    /** branchIds: görebildiği şubeler, boşsa hepsi; null gelirse dokunulmaz. password düzenlemede boş bırakılırsa değişmez. Rol zorunludur: hazır yetki yoktur. */
    public record UserInput(@NotBlank @Size(max = 60) String username, @NotBlank @Size(max = 120) String fullName,
                            Long roleId, boolean active, @Size(max = 72) String password, List<Long> branchIds, @jakarta.validation.constraints.Email @Size(max = 160) String email) {}

    @GetMapping
    List<UserDto> list() {
        var roles = roles();
        return users.findAllByOrderByFullName().stream().filter(u -> !u.isService()).map(u -> dto(u, roles)).toList();
    }

    @PostMapping
    UserDto create(@Valid @RequestBody UserInput in) {
        return save(new AppUser(), in);
    }

    @PutMapping("/{id}")
    UserDto update(@PathVariable Long id, @Valid @RequestBody UserInput in) {
        AppUser u = users.findById(id).orElseThrow(() -> ApiException.notFound("Kullanıcı"));
        if (u.getId().equals(currentUser.get().getId()) && (!in.active() || pick(in).role() != AppUser.Role.ADMIN))
            throw ApiException.rule("Kendi yöneticiliğinizi kaldıramaz veya hesabınızı pasifleştiremezsiniz");
        return save(u, in);
    }

    private UserDto save(AppUser u, UserInput in) {
        boolean hasPassword = in.password() != null && !in.password().isBlank();
        if (u.getId() == null && !hasPassword) throw ApiException.rule("Yeni kullanıcı için şifre gerekli");
        if (hasPassword) {
            if (in.password().length() < 8) throw ApiException.rule("Şifre en az 8 karakter olmalı");
            u.setPasswordHash(encoder.encode(in.password()));
        }
        u.setUsername(in.username().trim());
        u.setFullName(in.fullName().trim());
        RoleRow r = pick(in);
        u.setRole(r.role());
        u.setAccessRoleId(r.id());
        // Ortak bulutta firmanın paketindeki kullanıcı sayısı: etkin kullanıcı eklenirken ya da pasif kullanıcı açılırken sorulur
        if (in.active() && !u.isActive() || in.active() && u.getId() == null) seat(u.getId());
        u.setActive(in.active());
        u.setEmail(in.email() == null || in.email().isBlank() ? null : in.email().trim().toLowerCase(java.util.Locale.ROOT));
        AppUser saved = users.save(u);
        if (in.branchIds() != null) {
            jdbc.sql("delete from app_user_branch where user_id = :u").param("u", saved.getId()).update();
            for (Long b : new java.util.LinkedHashSet<>(in.branchIds())) jdbc.sql("insert into app_user_branch (user_id, branch_id) values (:u, :b)").param("u", saved.getId()).param("b", b).update();
        }
        return dto(saved, roles());
    }

    private void seat(Long self) {
        com.derli.tenant.Tenants.State st = tenants.state();
        if (st == null || st.userLimit() == null) return;
        long active = jdbc.sql("select count(*) from app_user where active and not service and id <> :me").param("me", self == null ? -1L : self).query(Long.class).single();
        if (active >= st.userLimit())
            throw ApiException.rule("Paketinizde %d kullanıcı var ve hepsi dolu. Yeni kullanıcı için bir kullanıcıyı pasife alın ya da paketinizi büyütün.".formatted(st.userLimit()));
    }

    public record Seats(long used, Integer limit) {}

    @GetMapping("/seats")
    Seats seats() {
        com.derli.tenant.Tenants.State st = tenants.state();
        return new Seats(jdbc.sql("select count(*) from app_user where active and not service").query(Long.class).single(), st == null ? null : st.userLimit());
    }

    private RoleRow pick(UserInput in) {
        if (in.roleId() == null) throw ApiException.rule("Rol seçin");
        return roles().stream().filter(x -> x.id().equals(in.roleId())).findFirst().orElseThrow(() -> ApiException.notFound("Rol"));
    }
}
