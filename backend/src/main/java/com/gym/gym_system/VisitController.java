package com.gym.gym_system;

import static com.gym.gym_system.GymModels.*;

import jakarta.validation.Valid;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Base64;
import java.util.HexFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
class VisitController {
    private final VisitCodes visits;
    VisitController(VisitCodes visits) { this.visits = visits; }

    @PostMapping("/api/member/check-in-code")
    ResponseEntity<VisitCode> issue(@AuthenticationPrincipal MemberPortalModels.Principal actor) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(visits.issue(actor));
    }

    @PostMapping("/api/check-ins/scan")
    @ResponseStatus(HttpStatus.CREATED)
    CheckInView scan(@AuthenticationPrincipal GymPrincipal actor, @Valid @RequestBody VisitScan input) {
        return visits.scan(actor, input.token());
    }
}

@Service
class VisitCodes {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final long VALID_SECONDS = 60L;
    private final GymStore db;
    private final GymOperations ops;
    private final MemberPortal portal;
    private final Clock clock;

    VisitCodes(GymStore db, GymOperations ops, MemberPortal portal, Clock clock) {
        this.db = db; this.ops = ops; this.portal = portal; this.clock = clock;
    }

    @Transactional
    VisitCode issue(MemberPortalModels.Principal actor) {
        long gym = actor.gymId();
        db.lockGym(gym);
        var member = portal.activeMember(actor);
        ops.requireCoverage(gym, member.id, LocalDate.now(clock), "A valid membership is required for attendance today.");
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        var previous = db.entityManager().createQuery("""
            from AttendanceCode where gymId=:gym and memberId=:member
            """, AttendanceCode.class).setParameter("gym", gym).setParameter("member", member.id)
            .getResultStream().findFirst().orElse(null);
        AttendanceCode code = previous == null ? new AttendanceCode() : previous;
        code.memberId = member.id;
        code.tokenHash = fingerprint(token);
        code.expiresAt = clock.instant().plusSeconds(VALID_SECONDS);
        code.consumedAt = null;
        if (previous == null) db.add(code, gym);
        return new VisitCode(token, code.expiresAt);
    }

    @Transactional
    CheckInView scan(GymPrincipal actor, String token) {
        long gym = actor.gymId();
        // This tenant lock is also acquired by check-in, visit corrections, and code rotation.
        db.lockGym(gym);
        var code = db.entityManager().createQuery("""
            from AttendanceCode where gymId=:gym and tokenHash=:tokenHash
            """, AttendanceCode.class).setParameter("gym", gym).setParameter("tokenHash", fingerprint(token))
            .getResultStream().findFirst().orElse(null);
        if (code == null || !clock.instant().isBefore(code.expiresAt)) throw invalid();
        if (code.consumedAt != null)
            throw ApiProblem.conflict("ALREADY_CHECKED_IN", "This visit code was already accepted.");
        var entry = ops.checkIn(actor, code.memberId, "QR");
        code.consumedAt = clock.instant();
        return entry;
    }

    private static String fingerprint(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 required", e);
        }
    }

    private static ApiProblem invalid() {
        return ApiProblem.conflict("QR_INVALID", "This code is not valid at this gym. Open a new code or use manual check-in.");
    }
}
