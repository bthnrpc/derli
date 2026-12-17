package com.derli.security;

import com.derli.common.ApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class CurrentUser {
    private final AppUserRepository users;

    /** Pasifleştirilen veya rolü değişen kullanıcının açık oturumu da geçersiz sayılır. */
    public AppUser get() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return users.findByUsername(auth == null ? "" : auth.getName())
                .filter(AppUser::isActive)
                .filter(u -> auth.getAuthorities().stream()
                        .anyMatch(a -> ("ROLE_" + u.getRole()).equals(a.getAuthority())))
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "Oturum geçersiz, tekrar giriş yapın"));
    }

    public boolean isTechnician() {
        return get().getRole() == AppUser.Role.TECHNICIAN;
    }
}
