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
 * Burada yalnızca oturum ve yöneticiye özel uçlar denetlenir; bölüm düzeyi, özel izin ve "bir bölüme ait olmayan uç ofis ister" kuralı Access'tedir.
 */
@Configuration
public class SecurityConfig implements WebMvcConfigurer {
    private final CurrentUser currentUser;
    private final Modules modules;
    private final Access access;
    private final org.springframework.web.servlet.HandlerInterceptor branches;
    private final org.springframework.jdbc.core.simple.JdbcClient jdbc;
    private final Audit audit;

    SecurityConfig(Audit audit, org.springframework.jdbc.core.simple.JdbcClient jdbc, CurrentUser currentUser, Modules modules, Access access, @org.springframework.beans.factory.annotation.Qualifier("branchInterceptor") org.springframework.web.servlet.HandlerInterceptor branches) {
        this.branches = branches;
        this.audit = audit;
        this.jdbc = jdbc;
        this.access = access;
        this.currentUser = currentUser;
        this.modules = modules;
    }

    @Bean
    SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        return http
                // Anahtarla çalışan uçlarda oturum çerezi geçmez (KeyAuth), bu yüzden sahte istek koruması orada gereksizdir
                .csrf(csrf -> { csrf.spa(); csrf.ignoringRequestMatchers("/api/v1/**", "/api/mcp/**", "/api/public/oauth/**"); })
                .addFilterBefore(new com.derli.api.KeyAuth(jdbc), org.springframework.security.web.authentication.AnonymousAuthenticationFilter.class)
                .authorizeHttpRequests(a -> a
                        .requestMatchers("/api/auth/login", "/api/auth/csrf", "/api/auth/forgot", "/api/auth/reset", "/api/signup", "/api/signup/**", "/api/public/**").permitAll()
                        // Onay zincirini yalnız yönetici değiştirir
                        .requestMatchers(HttpMethod.PUT, "/api/requests/rules/**").hasRole("ADMIN")
                        .requestMatchers("/api/automation/**", "/api/keys/**", "/api/keys", "/api/assistant/config", "/api/assistant/log", "/api/einvoice/config", "/api/einvoice/config/**", "/api/channels/connections", "/api/channels/connections/**", "/api/google", "/api/google/**", "/api/audit/**", "/api/export/**", "/api/export").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/org").authenticated()
                        .requestMatchers("/api/users/**", "/api/roles/**", "/api/org/**").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.PUT, "/api/settings").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/settings/**").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.PUT, "/api/settings/**").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.DELETE, "/api/settings/**").hasRole("ADMIN")
                        .requestMatchers("/api/definitions/**", "/api/sales/history/**").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.PUT, "/api/modules/**", "/api/features/**").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/modules/**").hasRole("ADMIN")
                        .requestMatchers("/api/modules/firms/**", "/api/firms/**", "/api/firms").hasRole("ADMIN")
                        .requestMatchers("/api/**").authenticated()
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
                // Firma iki adımlı girişi zorunlu tutuyorsa kurmamış kullanıcı yalnızca kurulum uçlarına erişir
                if (TwoFactor.pending() && !req.getRequestURI().startsWith("/api/auth/")) throw new com.derli.common.ApiException(HttpStatus.FORBIDDEN, "Önce iki adımlı girişi kurun");
                return true;
            }
        }).addPathPatterns("/api/**").excludePathPatterns("/api/auth/login", "/api/auth/csrf", "/api/auth/logout", "/api/auth/forgot", "/api/auth/reset", "/api/signup", "/api/signup/**", "/api/public/**");
        registry.addInterceptor(audit).addPathPatterns("/api/**");
        registry.addInterceptor(modules).addPathPatterns("/api/**");
        registry.addInterceptor(access).addPathPatterns("/api/**");
        registry.addInterceptor(branches).addPathPatterns("/api/**").excludePathPatterns("/api/auth/login", "/api/auth/csrf", "/api/auth/logout", "/api/auth/forgot", "/api/auth/reset", "/api/signup", "/api/signup/**", "/api/public/**");
    }
}
