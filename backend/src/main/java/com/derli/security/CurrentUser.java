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

    private static final String KEY = "derli.kullanici";

    /**
     * Pasifleştirilen veya rolü değişen kullanıcının açık oturumu da geçersiz sayılır.
     * Kullanıcı istek başına bir kez okunur: yetki, şube ve iş kuralı denetimleri aynı istekte bu metodu defalarca çağırır,
     * her seferinde veritabanına gitmek sayfa başına yüzlerce gereksiz sorgu demekti. Önbellek yalnızca o isteğe aittir;
     * istekler ve firmalar arasında paylaşılmaz. Dönen kayıt bu yüzden değiştirilirse elle kaydedilmelidir (users.save).
     */
    public AppUser get() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        String name = auth == null ? "" : auth.getName();
        org.springframework.web.context.request.RequestAttributes req = org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
        if (req != null && req.getAttribute(KEY, org.springframework.web.context.request.RequestAttributes.SCOPE_REQUEST) instanceof AppUser cached && cached.getUsername().equals(name)) return cached;
        AppUser u = users.findByUsername(name)
                .filter(x -> x.isActive() || x.isService())
                // Yöneticiliği verilen ya da alınan kullanıcının açık oturumu geçersizdir; diğer yetkiler her istekte rolden okunur
                .filter(x -> (x.getRole() == AppUser.Role.ADMIN) == auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN")))
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "Oturum geçersiz, tekrar giriş yapın"));
        if (req != null) req.setAttribute(KEY, u, org.springframework.web.context.request.RequestAttributes.SCOPE_REQUEST);
        return u;
    }
}
