package com.gym.gym_system;

import static com.gym.gym_system.GymModels.*;

import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.beans.factory.annotation.Value;

record GymPrincipal(long gymId, long staffId, String username, Role role, String displayName,
                    String gymSlug, String gymName, String credentialVersion) implements Serializable {
    SessionView view() { return new SessionView(username, role, displayName, gymSlug, gymName); }
}

@Service
@Transactional(readOnly = true)
class GymAccounts {
    private final GymStore db;
    private final PasswordEncoder encoder;
    private final boolean registration;
    private final String missingHash;
    private final Clock clock;

    GymAccounts(GymStore db, PasswordEncoder encoder, Clock clock, @Value("${gym.registration:true}") boolean registration) {
        this.db = db;
        this.encoder = encoder;
        this.registration = registration;
        this.clock = clock;
        this.missingHash = encoder.encode("gymdesk-invalid-account");
    }

    GymPrincipal authenticate(Login data) {
        Gym gym = db.bySlug(key(data.gymSlug()));
        Staff account = gym == null || gym.archived ? null : db.staff(gym.id, key(data.username()));
        if (data.password().getBytes(StandardCharsets.UTF_8).length > 72 ||
                !encoder.matches(data.password(), account == null ? missingHash : account.passwordHash)
                || account == null || !account.active) throw ApiProblem.auth();
        return principal(gym, account);
    }

    @Transactional
    GymPrincipal register(Register data) {
        if (!registration) throw new ApiProblem(HttpStatus.FORBIDDEN, "REGISTRATION_CLOSED", "New gym registration is closed.");
        return createGym(data);
    }

    @Transactional
    GymPrincipal createGymByOperator(Register data) { return createGym(data); }

    private GymPrincipal createGym(Register data) {
        if (db.bySlug(data.gymSlug()) != null) throw ApiProblem.conflict("GYM_SLUG_EXISTS", "This gym code is already in use.");
        try {
            Gym gym = makeGym(data.gymSlug(), data.gymName());
            Staff owner = makeStaff(gym.id, data.username(), data.displayName(), Role.OWNER, data.password());
            SaaSSubscription subscription = new SaaSSubscription();
            subscription.gymId = gym.id;
            subscription.trialEndsOn = LocalDate.now(clock).plusDays(13);
            db.entityManager().persist(subscription);
            return principal(gym, owner);
        } catch (jakarta.persistence.PersistenceException e) {
            throw ApiProblem.conflict("GYM_SLUG_EXISTS", "This gym code is already in use.");
        }
    }

    GymPrincipal current(GymPrincipal old) {
        Gym gym = db.entityManager().find(Gym.class, old.gymId());
        if (gym == null || gym.archived) return null;
        Staff person;
        try { person = db.get(Staff.class, old.gymId(), old.staffId()); }
        catch (ApiProblem e) { return null; }
        // This tag never leaves the server. A password change no longer leaves
        // already-issued staff sessions valid, without requiring a schema change.
        if (!person.active || old.credentialVersion() == null
                || !MessageDigest.isEqual(old.credentialVersion().getBytes(StandardCharsets.US_ASCII),
                    credentialVersion(person.passwordHash).getBytes(StandardCharsets.US_ASCII))) return null;
        return principal(gym, person);
    }

    List<StaffView> staff(long gym) {
        return db.all(Staff.class, gym).stream().map(GymAccounts::view).toList();
    }

    @Transactional
    StaffView addStaff(long gym, StaffInput data) {
        db.lockGym(gym);
        return view(makeStaff(gym, data.username(), data.displayName(), data.role(), data.password()));
    }

    @Transactional
    StaffView changeStaff(long gym, long id, StaffUpdate data) {
        db.lockGym(gym);
        Staff staff = db.get(Staff.class, gym, id);
        if (staff.role == Role.OWNER && staff.active && (data.role() != Role.OWNER || !data.active())) {
            long owners = db.entityManager().createQuery(
                "select count(s) from Staff s where s.gymId = :gym and s.role = :role and s.active = true", Long.class)
                .setParameter("gym", gym).setParameter("role", Role.OWNER).getSingleResult();
            if (owners <= 1) throw ApiProblem.conflict("LAST_OWNER", "You must keep at least one active owner.");
        }
        staff.displayName = data.displayName().strip();
        staff.role = data.role();
        staff.active = data.active();
        if (data.password() != null) staff.passwordHash = hash(data.password());
        return view(staff);
    }

    Gym makeGym(String slug, String name) {
        Gym gym = new Gym();
        gym.name = name.strip();
        gym.slug = slug;
        db.entityManager().persist(gym);
        return gym;
    }

    Staff makeStaff(long gym, String username, String displayName, Role role, String password) {
        String name = key(username);
        if (db.staff(gym, name) != null) throw ApiProblem.conflict("USERNAME_EXISTS", "This username already exists for this gym.");
        Staff account = new Staff();
        account.username = name;
        account.displayName = displayName.strip();
        account.role = role;
        account.passwordHash = hash(password);
        return db.add(account, gym);
    }

    private String hash(String password) {
        if (password.isBlank() || password.getBytes(StandardCharsets.UTF_8).length > 72)
            throw ApiProblem.invalid("Choose a password of 10 to 72 UTF-8 bytes.");
        return encoder.encode(password);
    }
    private static String key(String text) { return text.strip().toLowerCase(Locale.ROOT); }
    private static GymPrincipal principal(Gym gym, Staff staff) {
        return new GymPrincipal(gym.id, staff.id, staff.username, staff.role, staff.displayName, gym.slug, gym.name,
            credentialVersion(staff.passwordHash));
    }
    private static String credentialVersion(String hash) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(
                ("nadi-orbit-staff-credential-v1:" + hash).getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
    private static StaffView view(Staff s) {
        return new StaffView(s.id, s.username, s.displayName, s.role, s.active);
    }
}
