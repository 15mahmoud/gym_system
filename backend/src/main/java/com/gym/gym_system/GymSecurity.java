package com.gym.gym_system;

import static com.gym.gym_system.GymModels.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import jakarta.validation.Valid;
import java.io.IOException;
import java.util.List;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.function.Supplier;
import org.springframework.context.annotation.*;
import org.springframework.http.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.util.StringUtils;

@Configuration
class GymSecurity {
    @Bean PasswordEncoder encoder() { return new BCryptPasswordEncoder(12); }
    @Bean HttpSessionSecurityContextRepository contexts() { return new HttpSessionSecurityContextRepository(); }
    @Bean CookieCsrfTokenRepository csrfRepository(
        @org.springframework.beans.factory.annotation.Value("${server.servlet.session.cookie.secure:false}") boolean secure) {
        var repo = CookieCsrfTokenRepository.withHttpOnlyFalse();
        repo.setCookieCustomizer(cookie -> cookie.sameSite("Lax").secure(secure));
        repo.setCookiePath("/");
        return repo;
    }

    @Bean
    SecurityFilterChain appSecurity(HttpSecurity http, CookieCsrfTokenRepository csrf, HttpSessionSecurityContextRepository contexts,
            GymAccounts accounts, ObjectMapper json, SecurityBoundary boundary, Clock clock) throws Exception {
        http.securityContext(s -> s.securityContextRepository(contexts))
            .requestCache(c -> c.disable())
            .formLogin(c -> c.disable()).httpBasic(c -> c.disable()).logout(c -> c.disable())
            .csrf(c -> c.csrfTokenRepository(csrf).csrfTokenRequestHandler(new AngularCsrfHandler()))
            .authorizeHttpRequests(c -> c
                .requestMatchers(HttpMethod.GET, "/api/auth/csrf").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/platform/plans", "/api/platform/payment-options").permitAll()
                .requestMatchers("/api/platform/billing", "/api/platform/billing/**").hasRole("OWNER")
                .requestMatchers("/api/imports", "/api/imports/**").hasRole("OWNER")
                .requestMatchers("/api/renewals/settings").hasRole("OWNER")
                .requestMatchers("/api/renewals", "/api/renewals/**").hasAnyRole("OWNER","RECEPTION")
                .requestMatchers("/api/member-staff", "/api/member-staff/**").hasAnyRole("OWNER","RECEPTION")
                .requestMatchers(HttpMethod.POST, "/api/auth/login", "/api/auth/register").permitAll()
                .requestMatchers(HttpMethod.PUT, "/api/gym-settings", "/api/members/*").hasRole("OWNER")
                .requestMatchers(HttpMethod.POST, "/api/members/*/archive", "/api/members/*/restore", "/api/check-ins/*/void").hasRole("OWNER")
                .requestMatchers("/api/expenses", "/api/staff", "/api/staff/**").hasRole("OWNER")
                .requestMatchers(HttpMethod.POST, "/api/plans", "/api/classes", "/api/classes/*/cancel").hasRole("OWNER")
                .requestMatchers(HttpMethod.PUT, "/api/plans/*", "/api/classes/*").hasRole("OWNER")
                .requestMatchers("/api/**").hasAnyRole("OWNER","RECEPTION")
                .anyRequest().permitAll())
            .exceptionHandling(c -> c
                .authenticationEntryPoint((req, res, e) -> error(json, res, 401, "UNAUTHENTICATED", "Please sign in."))
                .accessDeniedHandler((req, res, e) -> {
                    boolean csrfError = e instanceof CsrfException;
                    error(json, res, 403, csrfError ? "CSRF" : "FORBIDDEN",
                        csrfError ? "Refresh the page and try again." : "You do not have permission for this action.");
                }))
            .addFilterBefore(new RefreshStaffFilter(accounts, boundary, clock), AuthorizationFilter.class);
        return http.build();
    }

    static UsernamePasswordAuthenticationToken authentication(GymPrincipal principal) {
        return UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of(new SimpleGrantedAuthority("ROLE_" + principal.role())));
    }

    static void error(ObjectMapper json, HttpServletResponse res, int status, String code, String message) throws IOException {
        res.setStatus(status);
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        json.writeValue(res.getOutputStream(), new ErrorBody(message, code));
    }

    static class AngularCsrfHandler extends CsrfTokenRequestAttributeHandler {
        private final CsrfTokenRequestHandler xor = new XorCsrfTokenRequestAttributeHandler();
        @Override public void handle(HttpServletRequest req, HttpServletResponse res, Supplier<CsrfToken> token) {
            xor.handle(req, res, token);
        }
        @Override public String resolveCsrfTokenValue(HttpServletRequest req, CsrfToken token) {
            // A JSON client reads the raw cookie, whereas generated HTML attributes are masked.
            return StringUtils.hasText(req.getHeader(token.getHeaderName()))
                ? super.resolveCsrfTokenValue(req, token) : xor.resolveCsrfTokenValue(req, token);
        }
    }

    private static class RefreshStaffFilter extends OncePerRequestFilter {
        private final GymAccounts accounts;
        private final SecurityBoundary boundary;
        private final Clock clock;
        RefreshStaffFilter(GymAccounts accounts, SecurityBoundary boundary, Clock clock) {
            this.accounts = accounts;
            this.boundary = boundary;
            this.clock = clock;
        }

        @Override protected boolean shouldNotFilter(HttpServletRequest req) {
            String path = req.getRequestURI().substring(req.getContextPath().length());
            return !path.startsWith("/api/") || (path.startsWith("/api/auth/") && !path.equals("/api/auth/me"));
        }
        @Override protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
                throws ServletException, IOException {
            var stored = SecurityContextHolder.getContext().getAuthentication();
            if (stored != null && stored.getPrincipal() instanceof GymPrincipal prior) {
                var session = req.getSession(false);
                var expires = session == null ? null : session.getAttribute(GymAuthController.GYM_EXPIRES_KEY);
                boolean expired = boundary.production && (!(expires instanceof Instant until)
                    || !clock.instant().isBefore(until));
                var fresh = expired ? null : accounts.current(prior);
                var requestContext = SecurityContextHolder.createEmptyContext();
                if (fresh != null) requestContext.setAuthentication(authentication(fresh));
                else if (session != null) {
                    session.removeAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
                    session.removeAttribute(GymAuthController.GYM_EXPIRES_KEY);
                }
                SecurityContextHolder.setContext(requestContext);
            }
            chain.doFilter(req, res);
        }
    }
}

@RestController
@RequestMapping("/api/auth")
class GymAuthController {
    static final String GYM_EXPIRES_KEY = "NADI_ORBIT_GYM_EXPIRES";
    private final GymAccounts accounts;
    private final HttpSessionSecurityContextRepository contexts;
    private final CookieCsrfTokenRepository csrf;
    private final AuthThrottle throttle;
    private final Clock clock;

    GymAuthController(GymAccounts accounts, HttpSessionSecurityContextRepository contexts, CookieCsrfTokenRepository csrf, AuthThrottle throttle, Clock clock) {
        this.accounts = accounts;
        this.contexts = contexts;
        this.csrf = csrf;
        this.throttle = throttle;
        this.clock = clock;
    }

    @GetMapping("/csrf")
    Map<String, String> csrf(HttpServletRequest req, HttpServletResponse res) {
        var token = csrf.loadDeferredToken(req, res).get();
        return Map.of("token", token.getToken());
    }

    @PostMapping("/login")
    SessionView login(@RequestBody @Valid Login data, HttpServletRequest req, HttpServletResponse res) {
        throttle.gymLogin(data.gymSlug(), data.username(), req);
        return establish(accounts.authenticate(data), req, res);
    }

    @PostMapping("/register") @ResponseStatus(HttpStatus.CREATED)
    SessionView register(@RequestBody @Valid Register data, HttpServletRequest req, HttpServletResponse res) {
        throttle.register(req);
        return establish(accounts.register(data), req, res);
    }

    @GetMapping("/me")
    SessionView me(@AuthenticationPrincipal GymPrincipal principal) { return principal.view(); }

    @PostMapping("/logout") @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout(HttpServletRequest req, HttpServletResponse res) {
        contexts.saveContext(SecurityContextHolder.createEmptyContext(), req, res);
        if (req.getSession(false) != null) req.getSession(false).removeAttribute(GYM_EXPIRES_KEY);
        SecurityContextHolder.clearContext();
        csrf.saveToken(null, req, res);
    }

    private SessionView establish(GymPrincipal principal, HttpServletRequest req, HttpServletResponse res) {
        if (req.getSession(false) != null) req.changeSessionId();
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(GymSecurity.authentication(principal));
        SecurityContextHolder.setContext(context);
        contexts.saveContext(context, req, res);
        req.getSession().setAttribute(GYM_EXPIRES_KEY, clock.instant().plusSeconds(8 * 60 * 60));
        csrf.saveToken(null, req, res);
        return principal.view();
    }
}
