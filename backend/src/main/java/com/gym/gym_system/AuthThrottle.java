package com.gym.gym_system;

import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Bounded app-side limits. Use network limits and shared rate limiting at ingress
 * on a multi-instance deployment. Logical account limits do not depend on forwarded IP.
 */
@Component
class AuthThrottle {
    private static final int MAX_KEYS = 20_000;
    private final Map<String, Window> limits = new HashMap<>();
    private final Clock clock;
    private long swept;
    private final SecurityBoundary boundary;

    AuthThrottle(Clock clock, SecurityBoundary boundary) {
        this.clock = clock;
        this.boundary = boundary;
    }

    void gymLogin(String gym, String username, HttpServletRequest request) {
        if (!boundary.production && boundary.demo && SecurityBoundary.local(request)) return;
        check("gym-edge", boundary.clientIp(request), 240, 60);
        check("gym-account", normalize(gym) + ":" + normalize(username), 8, 600);
    }

    void register(HttpServletRequest request) {
        if (!boundary.production && boundary.demo && SecurityBoundary.local(request)) return;
        check("gym-registration-edge", boundary.clientIp(request), 30, 300);
    }

    void operator(HttpServletRequest request) {
        if (!boundary.production && boundary.demo && SecurityBoundary.local(request)) return;
        check("operator-edge", boundary.clientIp(request), 20, 600);
        check("operator", "platform", 8, 600);
    }

    synchronized void check(String scope, String identity, int maximum, long seconds) {
        long now = clock.instant().getEpochSecond();
        if (now - swept >= 60 || limits.size() >= MAX_KEYS) {
            limits.values().removeIf(w -> now >= w.until);
            swept = now;
        }
        String key = scope + ":" + digest(identity);
        Window window = limits.get(key);
        if (window == null || now >= window.until) {
            if (window == null && limits.size() >= MAX_KEYS) throw slowed();
            limits.put(key, new Window(now + seconds, 1));
        } else if (window.hits >= maximum) {
            throw slowed();
        } else {
            limits.put(key, new Window(window.until, window.hits + 1));
        }
    }

    private static String normalize(String s) {
        return s == null ? "" : s.strip().toLowerCase(Locale.ROOT);
    }

    private static String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static ApiProblem slowed() {
        return new ApiProblem(HttpStatus.TOO_MANY_REQUESTS, "TRY_LATER", "Too many attempts. Try again later.");
    }

    private record Window(long until, int hits) {}
}
