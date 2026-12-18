package com.gym.gym_system;

import static com.gym.gym_system.MemberPortalModels.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Base64;
import java.util.HexFormat;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** No phone possession claim is made. Reception must verify identity and the enrollment receipt. */
@Service
@Transactional(readOnly=true)
class MemberPasswords {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int RECOVERY_SECONDS = 15 * 60;
    private static final String CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

    private final GymStore db;
    private final MemberPortal portal;
    private final PasswordEncoder encoder;
    private final Clock clock;
    private final boolean enabled;
    private final String dummyHash;

    MemberPasswords(GymStore db, MemberPortal portal, PasswordEncoder encoder, Clock clock,
                    @Value("${gym.member.password-enabled:false}") boolean enabled) {
        this.db = db;
        this.portal = portal;
        this.encoder = encoder;
        this.clock = clock;
        this.enabled = enabled;
        this.dummyHash = encoder.encode(randomToken());
    }

    boolean enabled() { return enabled; }

    void requireEnabled() {
        if (!enabled) throw new ApiProblem(HttpStatus.SERVICE_UNAVAILABLE,
            "MEMBER_PASSWORD_UNAVAILABLE", "Member password registration is not enabled.");
    }

    void requireSmsMode() {
        if (enabled) throw new ApiProblem(HttpStatus.SERVICE_UNAVAILABLE,
            "OTP_UNAVAILABLE", "Use your member password or ask reception to help you enroll.");
    }

    @Transactional
    RegistrationReceipt register(String slug, Registration request) {
        requireEnabled();
        Gym gym = portal.publicRecord(slug);
        String phone = MemberPortal.normalize(request.phone());
        String password = validateNewPassword(request.password());
        // Run BCrypt even when no new account will be created to reduce existence signals.
        String encoded = encoder.encode(password);
        String reviewCode = newReviewCode();
        db.lockGym(gym.id);
        if (portal.accountByPhone(gym.id, phone) == null) {
            var account = new MemberPortalAccount();
            account.phone = phone;
            account.submittedName = request.name().strip();
            account.createdAt = clock.instant();
            account.status = "PENDING";
            account.passwordHash = encoded;
            account.enrollmentProofHash = digest(reviewCode);
            var candidates = portal.historical(gym.id, phone);
            if (candidates.size() == 1) account.proposedMemberId = candidates.get(0).id;
            db.add(account, gym.id);
        }
        // Always identical shape. A repeated or already-bound phone needs staff recovery.
        return new RegistrationReceipt("SUBMITTED", reviewCode);
    }

    Principal login(String slug, PasswordLogin request) {
        requireEnabled();
        Gym gym = portal.publicRecord(slug);
        String phone = MemberPortal.normalize(request.phone());
        String password = request.password();
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) throw invalidLogin();

        MemberPortalAccount account = portal.accountByPhone(gym.id, phone);
        String hash = account == null || account.passwordHash == null ? dummyHash : account.passwordHash;
        boolean valid = encoder.matches(password, hash);
        if (!valid || account == null || account.passwordHash == null) throw invalidLogin();
        if (account.memberId != null) {
            Member member = db.get(Member.class,gym.id,account.memberId);
            if (member.archived || !account.phone.equals(MemberPortal.normalizedOrNull(member.phone))) throw invalidLogin();
        }
        return new Principal(gym.id, account.id, account.sessionVersion);
    }

    @Transactional
    RecoveryGrant issue(GymPrincipal staff, long memberId) {
        requireEnabled();
        long gym = staff.gymId();
        db.lockGym(gym);
        Member member = db.get(Member.class, gym, memberId);
        String phone = MemberPortal.normalizedOrNull(member.phone);
        if (member.archived || phone == null) throw ApiProblem.conflict("MEMBER_NOT_RECOVERABLE",
            "Restore the member and confirm their valid phone number before issuing recovery.");
        var candidates = portal.historical(gym,phone);
        if (candidates.size() != 1 || !candidates.get(0).id.equals(member.id))
            throw ApiProblem.conflict("LINK_AMBIGUOUS","Reconcile duplicate member phone records before issuing recovery.");

        MemberPortalAccount byMember = db.entityManager()
            .createQuery("from MemberPortalAccount where gymId=:gym and memberId=:member",MemberPortalAccount.class)
            .setParameter("gym",gym).setParameter("member",memberId).getResultStream().findFirst().orElse(null);
        MemberPortalAccount byPhone = portal.accountByPhone(gym, phone);
        if (byMember != null && byPhone != null && !byMember.id.equals(byPhone.id)
            || byPhone != null && byPhone.memberId != null && !byPhone.memberId.equals(member.id))
            throw ApiProblem.conflict("LINK_AMBIGUOUS","The member and phone have different portal accounts.");
        MemberPortalAccount account = byMember != null ? byMember : byPhone;
        if (account == null) {
            account = new MemberPortalAccount();
            account.phone = phone;
            account.submittedName = member.name;
            account.status = "PENDING";
            account.createdAt = clock.instant();
            db.add(account,gym);
        }
        account.phone = phone;
        account.proposedMemberId = member.id;
        // Any old password/receipt/session must stop working as soon as staff resets the login.
        account.passwordHash = null;
        account.enrollmentProofHash = null;
        account.sessionVersion++;
        String token = randomToken();
        account.recoveryTokenHash = digest(token);
        account.recoveryExpiresAt = clock.instant().plusSeconds(RECOVERY_SECONDS);
        audit(db,clock,staff,memberId,"RECOVERY_ISSUED");
        return new RecoveryGrant(token, RECOVERY_SECONDS);
    }

    @Transactional
    void recover(String slug, Recovery request) {
        requireEnabled();
        Gym gym = portal.publicRecord(slug);
        String password = validateNewPassword(request.password());
        String tokenHash = digest(request.token());
        db.lockGym(gym.id);
        var account = db.entityManager().createQuery(
            "from MemberPortalAccount where gymId=:gym and recoveryTokenHash=:hash",
            MemberPortalAccount.class).setParameter("gym",gym.id).setParameter("hash",tokenHash)
            .getResultStream().findFirst().orElse(null);
        if (account == null || account.proposedMemberId == null || account.recoveryExpiresAt == null
                || !account.recoveryExpiresAt.isAfter(clock.instant())) throw invalidRecovery();
        var member = db.get(Member.class,gym.id,account.proposedMemberId);
        if (member.archived || !account.phone.equals(MemberPortal.normalizedOrNull(member.phone))) throw invalidRecovery();
        var candidates = portal.historical(gym.id,account.phone);
        if (candidates.size() != 1 || !candidates.get(0).id.equals(member.id)) throw invalidRecovery();
        account.memberId = member.id;
        account.submittedName = member.name;
        account.status = "ACTIVE";
        account.passwordHash = encoder.encode(password);
        account.enrollmentProofHash = null;
        account.recoveryTokenHash = null;
        account.recoveryExpiresAt = null;
        account.sessionVersion++;
    }

    static void audit(GymStore db, Clock clock, GymPrincipal staff, long memberId, String action) {
        db.appendMemberAudit(staff.gymId(),memberId,staff.staffId(),action,clock.instant());
    }

    static boolean validReviewCode(String code, String storedHash) {
        return code != null && storedHash != null && MessageDigest.isEqual(
            digest(code.toUpperCase(java.util.Locale.ROOT)).getBytes(StandardCharsets.US_ASCII),
            storedHash.getBytes(StandardCharsets.US_ASCII));
    }

    private static String validateNewPassword(String password) {
        if (password.codePointCount(0,password.length()) < 12 || password.getBytes(StandardCharsets.UTF_8).length > 72)
            throw ApiProblem.invalid("Use at least 12 characters and up to 72 UTF-8 bytes for your password.");
        return password;
    }

    private static String newReviewCode() {
        var result = new StringBuilder(12);
        for (int i = 0; i < 12; i++) result.append(CODE_ALPHABET.charAt(RANDOM.nextInt(CODE_ALPHABET.length())));
        return result.toString();
    }

    private static String randomToken() {
        byte[] value = new byte[32];
        RANDOM.nextBytes(value);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }

    private static String digest(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    private static ApiProblem invalidLogin() {
        return new ApiProblem(HttpStatus.UNAUTHORIZED,"MEMBER_INVALID_CREDENTIALS","Check your phone and password.");
    }
    private static ApiProblem invalidRecovery() {
        return new ApiProblem(HttpStatus.BAD_REQUEST,"MEMBER_RECOVERY_INVALID","This recovery link is invalid or expired.");
    }
}
