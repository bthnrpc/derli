package com.derli.security;

import com.derli.common.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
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

    public record UserDto(Long id, String username, String fullName, AppUser.Role role, boolean active) {
        static UserDto of(AppUser u) {
            return new UserDto(u.getId(), u.getUsername(), u.getFullName(), u.getRole(), u.isActive());
        }
    }
    /** password düzenlemede boş bırakılırsa değişmez. */
    public record UserInput(@NotBlank @Size(max = 60) String username, @NotBlank @Size(max = 120) String fullName,
                            @NotNull AppUser.Role role, boolean active, @Size(max = 72) String password) {}

    @GetMapping
    List<UserDto> list() {
        return users.findAllByOrderByFullName().stream().map(UserDto::of).toList();
    }

    @PostMapping
    UserDto create(@Valid @RequestBody UserInput in) {
        return save(new AppUser(), in);
    }

    @PutMapping("/{id}")
    UserDto update(@PathVariable Long id, @Valid @RequestBody UserInput in) {
        AppUser u = users.findById(id).orElseThrow(() -> ApiException.notFound("Kullanıcı"));
        if (u.getId().equals(currentUser.get().getId()) && (!in.active() || in.role() != u.getRole()))
            throw ApiException.rule("Kendi rolünüzü değiştiremez veya hesabınızı pasifleştiremezsiniz");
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
        u.setRole(in.role());
        u.setActive(in.active());
        return UserDto.of(users.save(u));
    }
}
