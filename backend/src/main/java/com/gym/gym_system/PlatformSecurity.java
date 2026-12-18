package com.gym.gym_system;

import static com.gym.gym_system.PlatformModels.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.*;
import jakarta.validation.Valid;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.core.annotation.Order;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.filter.OncePerRequestFilter;

record PlatformPrincipal(String username, Instant expiresAt) implements java.io.Serializable {
    AdminView view() { return new AdminView(username,"Platform operator","PLATFORM_ADMIN"); }
}

@Configuration
class PlatformSecurity {
    @Bean
    AdminContexts adminContexts() { return new AdminContexts(); }

    // Each realm has an independent context. Production additionally separates hosts
    // and uses a host-only session cookie, so the public host never gets the operator cookie.
    static class AdminContexts {
        final HttpSessionSecurityContextRepository delegate=new HttpSessionSecurityContextRepository();
        AdminContexts() { delegate.setSpringSecurityContextKey("NADI_ORBIT_PLATFORM_CONTEXT"); }
    }

    @Bean @Order(1)
    SecurityFilterChain platformChain(HttpSecurity http, AdminContexts context, CookieCsrfTokenRepository csrf,
            ObjectMapper json, Clock clock) throws Exception {
        return http.securityMatcher("/api/platform/auth/**","/api/platform/admin/**",SecurityBoundary.ENTRY)
            .securityContext(s->s.securityContextRepository(context.delegate))
            .requestCache(s->s.disable()).formLogin(s->s.disable()).httpBasic(s->s.disable()).logout(s->s.disable())
            .csrf(s->s.csrfTokenRepository(csrf).csrfTokenRequestHandler(new GymSecurity.AngularCsrfHandler()))
            .authorizeHttpRequests(s->s
                .requestMatchers(HttpMethod.GET,SecurityBoundary.ENTRY).permitAll()
                .requestMatchers(HttpMethod.POST,"/api/platform/auth/login").permitAll()
                .anyRequest().hasRole("PLATFORM_ADMIN"))
            .exceptionHandling(s->s
                .authenticationEntryPoint((req,res,e)->GymSecurity.error(json,res,401,"UNAUTHENTICATED","Please sign in as a platform operator."))
                .accessDeniedHandler((req,res,e)->GymSecurity.error(json,res,403,e instanceof CsrfException?"CSRF":"FORBIDDEN","This request is not permitted.")))
            .addFilterBefore(new ExpirationFilter(context.delegate, clock), AuthorizationFilter.class)
            .addFilterAfter(new OperatorAuditFilter(), AuthorizationFilter.class)
            .build();
    }

    private static class ExpirationFilter extends OncePerRequestFilter {
        private final HttpSessionSecurityContextRepository contexts;
        private final Clock clock;
        ExpirationFilter(HttpSessionSecurityContextRepository contexts, Clock clock) {
            this.contexts = contexts;
            this.clock = clock;
        }
        @Override protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
                throws ServletException, IOException {
            var stored = SecurityContextHolder.getContext().getAuthentication();
            if (stored != null && stored.getPrincipal() instanceof PlatformPrincipal p
                    && (p.expiresAt() == null || !clock.instant().isBefore(p.expiresAt()))) {
                var clean = SecurityContextHolder.createEmptyContext();
                contexts.saveContext(clean, req, res);
                SecurityContextHolder.setContext(clean);
            }
            chain.doFilter(req, res);
        }
    }

    private static class OperatorAuditFilter extends OncePerRequestFilter {
        private static final Logger log = LoggerFactory.getLogger("security.platform.audit");
        @Override protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
                throws ServletException, IOException {
            var path = req.getRequestURI().substring(req.getContextPath().length());
            try {
                chain.doFilter(req, res);
            } finally {
                var context = SecurityContextHolder.getContext().getAuthentication();
                if (!"GET".equals(req.getMethod()) && context != null && context.getPrincipal() instanceof PlatformPrincipal
                        && SecurityBoundary.under(path, "/api/platform/admin")) {
                    // Log the action group only; never log IDs, PII, payment references or tokens.
                    String area = SecurityBoundary.under(path, "/api/platform/admin/payments") ? "payments"
                        : SecurityBoundary.under(path, "/api/platform/admin/gyms") ? "gyms"
                        : SecurityBoundary.under(path, "/api/platform/admin/plans") ? "plans" : "other";
                    log.info("platform_change method={} area={} status={}", req.getMethod(), area, res.getStatus());
                }
            }
        }
    }
}

@RestController
class PlatformEntryController {
    private final PlatformAuthController platform;
    PlatformEntryController(PlatformAuthController platform) { this.platform = platform; }
    @GetMapping(SecurityBoundary.ENTRY)
    Map<String, Boolean> entry() {
        if (!platform.enabled) throw ApiProblem.missing();
        return Map.of("enabled", true, "mfaRequired", platform.totp != null);
    }
}

@RestController
@RequestMapping("/api/platform/auth")
class PlatformAuthController {
    private static final Logger log = LoggerFactory.getLogger("security.platform.audit");
    private final HttpSessionSecurityContextRepository contexts;
    private final CookieCsrfTokenRepository csrf;
    private final String username;
    private final String passwordHash;
    private final PasswordEncoder encoder;
    final boolean enabled;
    private final SecurityBoundary boundary;
    private final AuthThrottle throttle;
    private final Clock clock;
    private final JdbcTemplate jdbc;
    final byte[] totp;
    private final AtomicLong localTotpStep = new AtomicLong(-1);

    PlatformAuthController(PlatformSecurity.AdminContexts context, CookieCsrfTokenRepository csrf, PasswordEncoder encoder,
            SecurityBoundary boundary, AuthThrottle throttle, Clock clock, JdbcTemplate jdbc,
            @Value("${gym.admin.username:}") String configuredUser,
            @Value("${gym.admin.password:}") String configuredPassword,
            @Value("${gym.admin.totp-secret:}") String totpSecret) {
        this.contexts=context.delegate; this.csrf=csrf; this.encoder=encoder; this.boundary=boundary;
        this.throttle=throttle; this.clock=clock; this.jdbc=jdbc;
        String password;
        if(boundary.demo && !boundary.production && configuredUser.isBlank() && configuredPassword.isBlank()) {
            username="platform"; password="OrbitAdmin!2026"; enabled=true;
        } else {
            username=configuredUser.strip(); password=configuredPassword;
            enabled=!username.isBlank() && SecurityBoundary.validAdminPassword(password);
        }
        totp=totpSecret.isBlank()?null:TotpVerifier.decode(totpSecret);
        if(boundary.production && (!enabled || totp==null)) throw new IllegalStateException("Production platform MFA is required.");
        passwordHash=encoder.encode(enabled?password:"nadi-orbit-disabled-platform-user");
    }

    @PostMapping("/login")
    AdminView login(@RequestBody @Valid AdminLogin in, HttpServletRequest req,HttpServletResponse res) {
        if (!enabled) throw ApiProblem.missing();
        throttle.operator(req);
        boolean passwordMatches = in.password().getBytes(StandardCharsets.UTF_8).length <= 72
            && encoder.matches(in.password(),passwordHash);
        boolean userMatches = MessageDigest.isEqual(username.getBytes(StandardCharsets.UTF_8),
            in.username().strip().getBytes(StandardCharsets.UTF_8));
        long accepted = totp == null ? 0 : TotpVerifier.matchingStep(totp, in.totp(), clock.instant());
        if (!passwordMatches || !userMatches || accepted < 0 || (totp != null && !consume(accepted))) {
            log.warn("platform_auth rejected");
            throw new ApiProblem(HttpStatus.UNAUTHORIZED,"INVALID_CREDENTIALS","Check the platform credentials.");
        }
        if(req.getSession(false)!=null) req.changeSessionId();
        var actor=new PlatformPrincipal(username, clock.instant().plusSeconds(2L * 60 * 60));
        var authentication=UsernamePasswordAuthenticationToken.authenticated(actor,null,List.of(new SimpleGrantedAuthority("ROLE_PLATFORM_ADMIN")));
        var context=SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        contexts.saveContext(context,req,res);
        if (boundary.production) req.getSession().setMaxInactiveInterval(15 * 60);
        csrf.saveToken(null,req,res);
        log.info("platform_auth accepted");
        return actor.view();
    }

    private boolean consume(long accepted) {
        if (boundary.production) {
            return jdbc.update("UPDATE orbit_operator_totp SET last_step = ? WHERE id = 1 AND last_step < ?",
                accepted, accepted) == 1;
        }
        long prior;
        do {
            prior = localTotpStep.get();
            if (prior >= accepted) return false;
        } while (!localTotpStep.compareAndSet(prior, accepted));
        return true;
    }

    @GetMapping("/me")
    AdminView me(@AuthenticationPrincipal PlatformPrincipal actor) { return actor.view(); }

    @PostMapping("/logout") @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout(HttpServletRequest req,HttpServletResponse res) {
        contexts.saveContext(SecurityContextHolder.createEmptyContext(),req,res);
        SecurityContextHolder.clearContext();
        csrf.saveToken(null,req,res);
        log.info("platform_auth logout");
    }
}
