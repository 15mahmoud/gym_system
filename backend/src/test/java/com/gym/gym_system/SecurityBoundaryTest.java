package com.gym.gym_system;

import static org.assertj.core.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class SecurityBoundaryTest {
    private static final String TEST_SECRET="GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";
    private final ObjectMapper json = new ObjectMapper();

    private SecurityBoundary prod() {
        return new SecurityBoundary(prodEnv(), json);
    }
    private MockEnvironment prodEnv() {
        var env = new MockEnvironment();
        env.setActiveProfiles("production");
        return env.withProperty("gym.security.public-host","gyms.example.com")
            .withProperty("gym.security.operator-host","ops.example.com")
            .withProperty("spring.datasource.url","jdbc:postgresql://db:5432/orbit")
            .withProperty("spring.datasource.username","orbit_runtime")
            .withProperty("spring.datasource.password","test-runtime-password")
            .withProperty("spring.jpa.hibernate.ddl-auto","validate")
            .withProperty("server.servlet.session.cookie.secure","true")
            .withProperty("server.servlet.session.cookie.http-only","true")
            .withProperty("server.servlet.session.cookie.same-site","lax")
            .withProperty("server.servlet.session.cookie.path","/")
            .withProperty("server.servlet.session.cookie.name","__Host-NadiOrbitSession")
            .withProperty("server.servlet.session.tracking-modes","cookie")
            .withProperty("server.forward-headers-strategy","none")
            .withProperty("gym.admin.username","localtestoperator")
            .withProperty("gym.admin.password","test-admin-password-only")
            .withProperty("gym.admin.totp-secret",TEST_SECRET);
    }

    private static MockHttpServletRequest request(String host, String path) {
        var q = new MockHttpServletRequest("GET", path);
        q.addHeader("Host", host);
        return q;
    }

    @Test void publicHostDoesNotReachOperatorByUsingForwardingHeaders() throws Exception {
        var boundary = prod();
        for (String p: new String[] {SecurityBoundary.ENTRY, "/api/platform/auth/login", "/api/platform/admin/plans"}) {
            var fromPublic = request("gyms.example.com", p);
            fromPublic.addHeader("X-Forwarded-Host", "ops.example.com");
            fromPublic.addHeader("Forwarded", "host=ops.example.com");
            var response = new MockHttpServletResponse();
            boundary.doFilter(fromPublic, response, (req, res) -> fail("operator must not reach handler on public host"));
            assertThat(response.getStatus()).isEqualTo(404);
            assertThat(response.getHeader("Cache-Control")).contains("no-store");
            assertThat(response.getContentAsString()).doesNotContain("operator");
        }
        assertThat(boundary.allowed(request("ops.example.com:443",SecurityBoundary.ENTRY),SecurityBoundary.ENTRY)).isTrue();
        assertThat(boundary.allowed(request("ops.example.com","/api/auth/csrf"),"/api/auth/csrf")).isTrue();
        assertThat(boundary.allowed(request("ops.example.com","/api/member/me"),"/api/member/me")).isFalse();
        assertThat(boundary.allowed(request("unlisted.example.com","/"),"/")).isFalse();
        for (String nonCanonical : new String[] {"/assets//logo.svg", "/assets/../logo.svg", "/assets/image%20name.png"}) {
            assertThat(boundary.allowed(request("gyms.example.com", nonCanonical), nonCanonical)).isFalse();
        }
        assertThat(boundary.allowed(request("gyms.example.com","/api/member/me"),"/api/member/me")).isTrue();
    }

    @Test void railwayHealthHostCanOnlyReadReadiness() {
        var boundary = prod();
        assertThat(boundary.allowed(request("healthcheck.railway.app","/healthz"),"/healthz")).isTrue();
        assertThat(boundary.allowed(request("gyms.example.com","/healthz"),"/healthz")).isTrue();
        assertThat(boundary.allowed(request("healthcheck.railway.app","/"),"/")).isFalse();
        assertThat(boundary.allowed(request("healthcheck.railway.app",SecurityBoundary.ENTRY),SecurityBoundary.ENTRY)).isFalse();
        var write = request("healthcheck.railway.app","/healthz");
        write.setMethod("POST");
        assertThat(boundary.allowed(write,"/healthz")).isFalse();
    }

    @Test void cameraIsAllowedOnlyForThePublicApplicationDocument() throws Exception {
        var boundary = prod();
        var publicPage = new MockHttpServletResponse();
        boundary.doFilter(request("gyms.example.com","/"), publicPage, (req,res)->{});
        assertThat(publicPage.getHeader("Permissions-Policy")).isEqualTo("camera=(self), microphone=(), geolocation=()");
        for (var endpoint : java.util.List.of(
                request("ops.example.com","/"),
                request("gyms.example.com","/api/check-ins"),
                request("gyms.example.com","/assets/scanner.js"),
                request("unknown.example.com","/"))) {
            var response = new MockHttpServletResponse();
            boundary.doFilter(endpoint, response, (req,res)->{});
            assertThat(response.getHeader("Permissions-Policy")).isEqualTo("camera=(), microphone=(), geolocation=()");
        }
    }

    @Test void previewClosesOperatorHostAndRoutesWhileKeepingPublicPage() {
        var preview = new SecurityBoundary(prodEnv().withProperty("gym.security.operator-disabled","true"), json);
        assertThat(preview.allowed(request("gyms.example.com","/"),"/")).isTrue();
        assertThat(preview.allowed(request("ops.example.com","/"),"/")).isFalse();
        for (String host : new String[] {"gyms.example.com","ops.example.com"}) {
            for (String path : new String[] {SecurityBoundary.ENTRY,"/api/platform/auth/login","/api/platform/admin/plans"}) {
                assertThat(preview.allowed(request(host,path),path)).isFalse();
            }
        }
    }

    @Test void localOnlyModeRejectsNonLoopbackRequestsAndRebindingHost() {
        var dev = new SecurityBoundary(new MockEnvironment(), json);
        var local = request("localhost:8081",SecurityBoundary.ENTRY);
        assertThat(SecurityBoundary.local(local)).isTrue();
        local.setRemoteAddr("192.0.2.15");
        assertThat(dev.allowed(local,SecurityBoundary.ENTRY)).isFalse();
        assertThat(dev.allowed(request("evil.example.com","/"),"/")).isFalse();
        assertThatThrownBy(() -> new SecurityBoundary(new MockEnvironment()
            .withProperty("server.address","0.0.0.0"),json)).isInstanceOf(IllegalStateException.class);
    }

    @Test void rateLimitIdentityOnlyUsesOneLiteralFromExactProductionProxy() {
        var boundary = new SecurityBoundary(prodEnv().withProperty("gym.security.trusted-proxy-ip","172.30.77.2"),json);
        var untrusted = request("gyms.example.com","/api/member/gyms/test/auth/start");
        untrusted.setRemoteAddr("172.30.77.3");
        untrusted.addHeader("X-Orbit-Client-IP","192.0.2.18");
        assertThat(boundary.clientIp(untrusted)).isEqualTo("172.30.77.3");
        var trusted = request("gyms.example.com","/api/member/gyms/test/auth/start");
        trusted.setRemoteAddr("172.30.77.2");
        trusted.addHeader("X-Forwarded-For","192.0.2.99");
        assertThat(boundary.clientIp(trusted)).isEqualTo("172.30.77.2");
        trusted.addHeader("X-Orbit-Client-IP","192.0.2.18");
        assertThat(boundary.clientIp(trusted)).isEqualTo("192.0.2.18");
        trusted.addHeader("X-Orbit-Client-IP","192.0.2.19");
        assertThat(boundary.clientIp(trusted)).isEqualTo("172.30.77.2");
        for (String invalid : new String[] {"192.0.2.18, 192.0.2.19", "a.example.com", " 192.0.2.18", "192.0.002.18",
                "[2001:db8::18]", "fe80::1%eth0", "192.0.2.999", "2001:db8:::1", "192.0.2.18:1234"}) {
            var garbage = request("gyms.example.com","/api/member/gyms/test/auth/start");
            garbage.setRemoteAddr("172.30.77.2");
            garbage.addHeader("X-Orbit-Client-IP",invalid);
            assertThat(boundary.clientIp(garbage)).isEqualTo("172.30.77.2");
        }
        var ipv6 = request("gyms.example.com","/api/member/gyms/test/auth/start");
        ipv6.setRemoteAddr("172.30.77.2");
        ipv6.addHeader("X-Orbit-Client-IP","2001:DB8::18");
        assertThat(boundary.clientIp(ipv6)).isEqualTo(SecurityBoundary.canonicalLiteral("2001:0db8:0:0:0:0:0:18"));
        assertThat(SecurityBoundary.canonicalLiteral("::ffff:192.0.2.18")).isEqualTo("192.0.2.18");
        var local = request("localhost","/api/member/gyms/test/auth/start");
        local.addHeader("X-Orbit-Client-IP","192.0.2.18");
        assertThat(new SecurityBoundary(new MockEnvironment(),json).clientIp(local)).isEqualTo("127.0.0.1");
        assertThatThrownBy(() -> new SecurityBoundary(prodEnv()
            .withProperty("gym.security.trusted-proxy-ip","proxy.example.com"),json))
            .isInstanceOf(IllegalStateException.class);
    }

    @Test void refusesUnsafeProductionConfiguration() {
        for (var setting : java.util.Map.of(
                "gym.demo","true",
                "gym.security.operator-host","gyms.example.com",
                "spring.datasource.url","jdbc:h2:mem:demo",
                "server.servlet.session.cookie.secure","false",
                "server.servlet.session.cookie.domain","example.com",
                "server.forward-headers-strategy","native",
                "gym.admin.password","OrbitAdmin!2026",
                "gym.admin.totp-secret","").entrySet()) {
            assertThatThrownBy(() -> new SecurityBoundary(prodEnv()
                .withProperty(setting.getKey(), setting.getValue()),json)).isInstanceOf(IllegalStateException.class);
        }
    }

    @Test void totpMatchesKnownRfcVectorInSixDigitMode() {
        byte[] decoded = TotpVerifier.decode(TEST_SECRET);
        assertThat(new String(decoded, StandardCharsets.US_ASCII)).isEqualTo("12345678901234567890");
        assertThat(TotpVerifier.code(decoded, 1)).isEqualTo("287082");
        assertThat(TotpVerifier.matchingStep(decoded,"287082",Instant.ofEpochSecond(59))).isEqualTo(1);
        assertThat(TotpVerifier.matchingStep(decoded,"287082",Instant.ofEpochSecond(90))).isEqualTo(-1);
        assertThat(TotpVerifier.matchingStep(decoded,"２８７０８２",Instant.ofEpochSecond(59))).isEqualTo(-1);
        assertThatThrownBy(() -> TotpVerifier.decode("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"))
            .isInstanceOf(IllegalStateException.class);
    }

    @Test void productionOperatorDoesNotReuseAnAcceptedCodeAcrossControllerRestarts() {
        var db = new org.springframework.jdbc.core.JdbcTemplate(new org.springframework.jdbc.datasource.DriverManagerDataSource(
            "jdbc:h2:mem:operator-replay-unit;DB_CLOSE_DELAY=-1","sa",""));
        db.execute("create table orbit_operator_totp (id integer primary key, last_step bigint not null)");
        db.update("insert into orbit_operator_totp(id,last_step) values (1,-1)");
        var boundary = prod();
        var clock = Clock.fixed(Instant.ofEpochSecond(59), ZoneOffset.UTC);
        var throttle = new AuthThrottle(clock, boundary);
        var enc = new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder(4);
        var csrf = org.springframework.security.web.csrf.CookieCsrfTokenRepository.withHttpOnlyFalse();
        var controller = new PlatformAuthController(new PlatformSecurity.AdminContexts(),csrf,enc,boundary,throttle,clock,
            db,"localtestoperator","test-admin-password-only",TEST_SECRET);
        try {
            assertThatThrownBy(() -> controller.login(
                new PlatformModels.AdminLogin("localtestoperator","test-admin-password-only","000000"),
                request("ops.example.com","/api/platform/auth/login"),new MockHttpServletResponse()))
                .isInstanceOf(ApiProblem.class);
            assertThat(db.queryForObject("select last_step from orbit_operator_totp where id=1",Long.class)).isEqualTo(-1);
            var proof = new PlatformModels.AdminLogin("localtestoperator","test-admin-password-only","287082");
            var first = controller.login(proof,request("ops.example.com","/api/platform/auth/login"),new MockHttpServletResponse());
            assertThat(first.role()).isEqualTo("PLATFORM_ADMIN");
            assertThat(db.queryForObject("select last_step from orbit_operator_totp where id=1",Long.class)).isEqualTo(1);
            var restarted = new PlatformAuthController(new PlatformSecurity.AdminContexts(),csrf,enc,boundary,throttle,clock,
                db,"localtestoperator","test-admin-password-only",TEST_SECRET);
            assertThatThrownBy(() -> restarted.login(proof,
                request("ops.example.com","/api/platform/auth/login"),new MockHttpServletResponse()))
                .isInstanceOf(ApiProblem.class);
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
            db.execute("drop table orbit_operator_totp");
        }
    }

    @Test void authThrottleFailsClosedOnExhaustedAccount() {
        var throttle = new AuthThrottle(Clock.fixed(Instant.EPOCH,ZoneOffset.UTC),prod());
        throttle.check("check","fixed",2,180);
        throttle.check("check","fixed",2,180);
        assertThatThrownBy(() -> throttle.check("check","fixed",2,180))
            .isInstanceOf(ApiProblem.class)
            .hasMessageContaining("Too many");
        throttle.check("other","fixed",2,180);
    }
}
