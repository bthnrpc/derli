package com.derli.security;

import com.derli.settings.Modules;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * HttpOnly oturum çerezi + CSRF. Token tarayıcı JS'ine hiç verilmez.
 * Varsayılan kural kapalı: /api altında açıkça izin verilmeyen her şey ofis/yönetici rolü ister.
 */
@Configuration
public class SecurityConfig implements WebMvcConfigurer {
    private final CurrentUser currentUser;
    private final Modules modules;
    private final Access access;
    private final org.springframework.web.servlet.HandlerInterceptor branches;

    SecurityConfig(CurrentUser currentUser, Modules modules, Access access, @org.springframework.beans.factory.annotation.Qualifier("branchInterceptor") org.springframework.web.servlet.HandlerInterceptor branches) {
        this.branches = branches;
        this.access = access;
        this.currentUser = currentUser;
        this.modules = modules;
    }

    @Bean
    SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        return http
                .csrf(csrf -> csrf.spa())
                .authorizeHttpRequests(a -> a
                        .requestMatchers("/api/auth/login", "/api/auth/csrf", "/api/signup", "/api/signup/info", "/api/public/**").permitAll()
                        .requestMatchers("/api/lookup/customers", "/api/lookup/devices", "/api/lookup/products", "/api/lookup/customer-sites").hasAnyRole("ADMIN", "OFFICE", "TECHNICIAN")
                        .requestMatchers("/api/auth/**", "/api/lookup/**", "/api/dashboard", "/api/notifications/**", "/api/comments/**", "/api/files/**", "/api/extra/**").authenticated()
                        // Proje ve iş erişimini ProjectService üyeliğe göre denetler
                        .requestMatchers("/api/projects/**", "/api/tasks/**").authenticated()
                        // Puantajda herkes yalnızca kendini görür, StaffController denetler
                        .requestMatchers("/api/staff/**").authenticated()
                        // Talebi her çalışan açar; kimin neyi göreceğini RequestController denetler. Onay zincirini yalnız yönetici değiştirir
                        .requestMatchers(HttpMethod.PUT, "/api/requests/rules/**").hasRole("ADMIN")
                        .requestMatchers("/api/requests/**", "/api/requests").authenticated()
                        .requestMatchers("/api/tickets/**").hasAnyRole("ADMIN", "OFFICE", "TECHNICIAN")
                        // Bilgi defterini herkes okur ve yazar; kayıt geçmişini kaydı görebilen görür (RecordAccess denetler)
                        .requestMatchers("/api/kb/**", "/api/kb", "/api/activity/**").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/org").authenticated()
                        .requestMatchers("/api/users/**", "/api/roles/**", "/api/org/**").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.PUT, "/api/settings").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/settings/**").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.PUT, "/api/settings/**").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.DELETE, "/api/settings/**").hasRole("ADMIN")
                        .requestMatchers("/api/definitions/**", "/api/sales/history/**").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.PUT, "/api/modules/**", "/api/features/**").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/modules/**").hasRole("ADMIN")
                        .requestMatchers("/api/modules/firms/**").hasRole("ADMIN")
                        .requestMatchers("/api/**").hasAnyRole("ADMIN", "OFFICE")
                        .anyRequest().permitAll())
                .exceptionHandling(e -> e.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .formLogin(f -> f.disable())
                .httpBasic(b -> b.disable())
                .logout(l -> l.disable())
                .build();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    UserDetailsService userDetailsService(AppUserRepository users) {
        return username -> users.findByUsername(username)
                .map(u -> User.withUsername(u.getUsername()).password(u.getPasswordHash())
                        .roles(u.getRole().name()).disabled(!u.isActive()).build())
                .orElseThrow(() -> new UsernameNotFoundException(username));
    }

    @Bean
    AuthenticationManager authenticationManager(UserDetailsService uds, PasswordEncoder encoder) {
        var provider = new DaoAuthenticationProvider(uds);
        provider.setPasswordEncoder(encoder);
        return new ProviderManager(provider);
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object handler) {
                currentUser.get();
                return true;
            }
        }).addPathPatterns("/api/**").excludePathPatterns("/api/auth/login", "/api/auth/csrf", "/api/auth/logout", "/api/signup", "/api/signup/info", "/api/public/**");
        registry.addInterceptor(modules).addPathPatterns("/api/**");
        registry.addInterceptor(access).addPathPatterns("/api/**");
        registry.addInterceptor(branches).addPathPatterns("/api/**").excludePathPatterns("/api/auth/login", "/api/auth/csrf", "/api/auth/logout", "/api/signup", "/api/signup/info", "/api/public/**");
    }
}
