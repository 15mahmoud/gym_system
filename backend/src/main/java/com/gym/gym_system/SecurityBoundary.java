package com.gym.gym_system;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Collections;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Host isolation deliberately uses the original Host header rather than Forwarded or
 * X-Forwarded-Host. Production additionally needs a private backend listener behind TLS.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
class SecurityBoundary extends OncePerRequestFilter {
    static final String ENTRY = "/api/platform/operator-entry";
    static final String CSP = "default-src 'none'; script-src 'self'; style-src 'self' 'unsafe-inline'; "
        + "img-src 'self' data: blob:; font-src 'self'; connect-src 'self'; "
        + "frame-ancestors 'none'; base-uri 'self'; form-action 'self'; object-src 'none'";
    private static final Pattern HOST = Pattern.compile(
        "(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z](?:[a-z0-9-]{0,61}[a-z0-9])?");
    private static final Pattern CANONICAL_PATH = Pattern.compile("/[A-Za-z0-9/._-]*");
    private static final Pattern AUTH_NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{2,47}");
    private static final Set<String> DISALLOWED_PASSWORDS = Set.of(
        "orbitadmin!2026", "nadiorbit-admin", "nadi-orbit-disabled-platform-user", "password", "changeme",
        "change-me", "change-me-in-production", "replaceme", "change-this-password");
    private final ObjectMapper json;
    final boolean production;
    final boolean demo;
    final String publicHost;
    final String operatorHost;
    private final String trustedProxyIp;
    private final boolean operatorDisabled;

    SecurityBoundary(Environment env, ObjectMapper json) {
        this.json = json;
        production = env.matchesProfiles("production");
        demo = env.getProperty("gym.demo", Boolean.class, false);
        publicHost = env.getProperty("gym.security.public-host", "").strip().toLowerCase(Locale.ROOT);
        operatorHost = env.getProperty("gym.security.operator-host", "").strip().toLowerCase(Locale.ROOT);
        operatorDisabled = env.getProperty("gym.security.operator-disabled", Boolean.class, false);
        trustedProxyIp = env.getProperty("gym.security.trusted-proxy-ip", "");
        if (production && !trustedProxyIp.isEmpty() && canonicalLiteral(trustedProxyIp) == null) {
            throw new IllegalStateException("Configure the trusted proxy address as one literal IP.");
        }
        var bind = env.getProperty("server.address", "127.0.0.1");
        if (!production && !loopbackAddress(bind)) {
            throw new IllegalStateException("Non-production listener must bind to loopback.");
        }
        if (!production) return;
        if (demo || env.matchesProfiles("demo")) throw new IllegalStateException("Demo is forbidden in production.");
        if (!dnsHost(publicHost) || !dnsHost(operatorHost) || publicHost.equals(operatorHost)) {
            throw new IllegalStateException("Configure distinct public and operator DNS hostnames.");
        }
        if (!env.getProperty("server.servlet.session.cookie.secure", Boolean.class, false)
            || !env.getProperty("server.servlet.session.cookie.http-only", Boolean.class, false)
            || !"lax".equalsIgnoreCase(env.getProperty("server.servlet.session.cookie.same-site", ""))
            || !"/".equals(env.getProperty("server.servlet.session.cookie.path", ""))
            || !env.getProperty("server.servlet.session.cookie.domain", "").isBlank()
            || !"__Host-NadiOrbitSession".equals(env.getProperty("server.servlet.session.cookie.name", ""))
            || !"cookie".equalsIgnoreCase(env.getProperty("server.servlet.session.tracking-modes", ""))
            || !"none".equalsIgnoreCase(env.getProperty("server.forward-headers-strategy", ""))) {
            throw new IllegalStateException("Production requires host-only secure cookies and disabled forwarded headers.");
        }
        if (!env.getProperty("spring.datasource.url", "").startsWith("jdbc:postgresql:")
            || env.getProperty("spring.datasource.username", "").isBlank()
            || "sa".equalsIgnoreCase(env.getProperty("spring.datasource.username", ""))
            || env.getProperty("spring.datasource.password", "").length() < 16
            || !"validate".equalsIgnoreCase(env.getProperty("spring.jpa.hibernate.ddl-auto", ""))) {
            throw new IllegalStateException("Production requires PostgreSQL, database credentials and schema validation.");
        }
        String user = env.getProperty("gym.admin.username", "").strip();
        String password = env.getProperty("gym.admin.password", "");
        if (!AUTH_NAME.matcher(user).matches() || !validAdminPassword(password)) {
            throw new IllegalStateException("Configure a non-demo production operator username and password.");
        }
        TotpVerifier.decode(env.getProperty("gym.admin.totp-secret", ""));
    }

    static boolean validAdminPassword(String password) {
        int len = password.getBytes(StandardCharsets.UTF_8).length;
        String lower = password.toLowerCase(Locale.ROOT).strip();
        return len >= 16 && len <= 72 && !lower.isBlank()
            && !DISALLOWED_PASSWORDS.contains(lower)
            && !lower.startsWith("replace-with")
            && !lower.startsWith("replace-me")
            && !lower.startsWith("change-me");
    }

    static boolean dnsHost(String host) {
        return host.length() <= 253 && HOST.matcher(host).matches()
            && !host.equals("localhost") && !host.endsWith(".localhost");
    }

    static boolean loopbackAddress(String host) {
        if (host == null) return false;
        return host.equals("127.0.0.1") || host.equals("::1") || host.equals("0:0:0:0:0:0:0:1")
            || host.equals("::ffff:127.0.0.1") || host.equals("0:0:0:0:0:ffff:7f00:1");
    }

    static boolean local(HttpServletRequest req) {
        var host = originalHost(req);
        return loopbackAddress(req.getRemoteAddr()) && ("localhost".equals(host)
            || "[::1]".equals(host) || "127.0.0.1".equals(host));
    }

    static String originalHost(HttpServletRequest req) {
        var values = Collections.list(req.getHeaders("Host"));
        if (values.size() > 1) return "";
        var value = values.isEmpty() ? req.getServerName() : values.get(0);
        if (value == null || value.isBlank() || value.length() > 260) return "";
        value = value.toLowerCase(Locale.ROOT);
        if (value.startsWith("[")) {
            return value.matches("^\\[::1\\](?::[0-9]{1,5})?$") ? "[::1]" : "";
        }
        int col = value.indexOf(':');
        if (col >= 0) {
            if (col == 0 || !value.substring(col + 1).matches("[0-9]{1,5}")) return "";
            value = value.substring(0, col);
        }
        return value.matches("[a-z0-9.-]+") ? value : "";
    }

    String clientIp(HttpServletRequest req) {
        String raw = req.getRemoteAddr();
        if (production && !trustedProxyIp.isEmpty() && trustedProxyIp.equals(raw)) {
            var values = Collections.list(req.getHeaders("X-Orbit-Client-IP"));
            if (values.size() == 1) {
                String forwarded = canonicalLiteral(values.get(0));
                if (forwarded != null) return forwarded;
            }
        }
        var peer = canonicalLiteral(raw);
        return peer == null ? "unknown-peer" : peer;
    }

    // No DNS lookups or ambiguous numeric/text forms. Normalize aliases to a
    // single key before limiting traffic, including IPv4-mapped IPv6 aliases.
    static String canonicalLiteral(String text) {
        if (text == null || text.isEmpty() || text.length() > 45) return null;
        if (text.indexOf(':') < 0) {
            byte[] v4 = ipv4(text);
            return v4 == null ? null : address(v4);
        }
        if (!text.matches("[0-9a-fA-F:.]+")) return null;
        String expanded = text;
        if (text.indexOf('.') >= 0) {
            int last = text.lastIndexOf(':');
            byte[] tail = ipv4(text.substring(last + 1));
            if (tail == null) return null;
            expanded = text.substring(0,last + 1)
                + Integer.toHexString((tail[0] & 255) * 256 + (tail[1] & 255)) + ":"
                + Integer.toHexString((tail[2] & 255) * 256 + (tail[3] & 255));
        }
        int split = expanded.indexOf("::");
        if (split >= 0 && expanded.indexOf("::",split + 2) >= 0) return null;
        String left = split < 0 ? expanded : expanded.substring(0,split);
        String right = split < 0 ? "" : expanded.substring(split + 2);
        String[] a = left.isEmpty() ? new String[0] : left.split(":",-1);
        String[] b = right.isEmpty() ? new String[0] : right.split(":",-1);
        int gaps = 8 - a.length - b.length;
        if ((split < 0 && gaps != 0) || (split >= 0 && gaps < 1)) return null;
        byte[] v6 = new byte[16];
        if (!writeHextets(v6, a, 0) || !writeHextets(v6, b, a.length + gaps)) return null;
        return address(v6);
    }

    private static byte[] ipv4(String text) {
        String[] parts = text.split("\\.",-1);
        if (parts.length != 4) return null;
        byte[] bytes = new byte[4];
        for (int i=0; i<parts.length; i++) {
            if (!parts[i].matches("0|[1-9][0-9]{0,2}")) return null;
            int val = Integer.parseInt(parts[i]);
            if (val > 255) return null;
            bytes[i] = (byte) val;
        }
        return bytes;
    }

    private static boolean writeHextets(byte[] output, String[] parts, int offset) {
        for (int i=0; i<parts.length; i++) {
            if (!parts[i].matches("[a-fA-F0-9]{1,4}")) return false;
            int val = Integer.parseInt(parts[i],16);
            output[(offset+i)*2] = (byte)(val >>> 8);
            output[(offset+i)*2+1] = (byte)val;
        }
        return true;
    }

    private static String address(byte[] bytes) {
        try {
            return InetAddress.getByAddress(bytes).getHostAddress();
        } catch (UnknownHostException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    static boolean under(String path, String prefix) {
        return path.equals(prefix) || path.startsWith(prefix + "/");
    }

    boolean operatorRoute(String path) {
        return under(path, ENTRY) || under(path, "/api/platform/auth") || under(path, "/api/platform/admin");
    }

    boolean allowed(HttpServletRequest req, String path) {
        // API slugs, hashes and asset filenames use unencoded ASCII. Reject ambiguous
        // request paths before making a Host/route decision, rather than relying on
        // proxy, security and MVC components to decode them the same way.
        if (!CANONICAL_PATH.matcher(path).matches() || path.contains("//")
            || path.endsWith("/.") || path.endsWith("/..") || path.contains("/./") || path.contains("/../")) {
            return false;
        }
        if (operatorDisabled && operatorRoute(path)) return false;
        if (!production) return local(req);
        var host = originalHost(req);
        if (host.isEmpty() || (Collections.list(req.getHeaders("Host")).size() != 1)) return false;
        if (path.equals("/healthz") && "healthcheck.railway.app".equals(host))
            return "GET".equals(req.getMethod());
        if (host.equals(publicHost)) return !operatorRoute(path);
        if (!operatorDisabled && host.equals(operatorHost)) {
            return !under(path, "/api") || operatorRoute(path) || path.equals("/api/auth/csrf");
        }
        return false;
    }

    @Override protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
        throws ServletException, IOException {
        String path = req.getRequestURI().substring(req.getContextPath().length());
        res.setHeader("Content-Security-Policy", CSP);
        res.setHeader("X-Content-Type-Options", "nosniff");
        res.setHeader("X-Frame-Options", "DENY");
        res.setHeader("Referrer-Policy", "no-referrer");
        // The staff scanner is part of the same-origin SPA. Only the public HTML
        // document can request camera permission; APIs and the private host cannot.
        boolean allowedRequest = allowed(req, path);
        boolean camera = allowedRequest && "GET".equals(req.getMethod())
            && (path.equals("/") || path.equals("/index.html"))
            && (!production || publicHost.equals(originalHost(req)));
        res.setHeader("Permissions-Policy", camera ? "camera=(self), microphone=(), geolocation=()"
            : "camera=(), microphone=(), geolocation=()");
        if (production) res.setHeader("Strict-Transport-Security", "max-age=31536000");
        if (under(path, "/api") || path.equals("/healthz")) {
            res.setHeader("Cache-Control", "no-store, max-age=0");
            res.setHeader("Pragma", "no-cache");
        }
        if (!allowedRequest) {
            res.setHeader("Cache-Control", "no-store");
            GymSecurity.error(json, res, 404, "NOT_FOUND", "Not found.");
            return;
        }
        chain.doFilter(req, res);
    }
}
