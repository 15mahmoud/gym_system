package com.gym.gym_system;

import jakarta.persistence.*;
import java.time.*;
import java.math.BigDecimal;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity @DynamicUpdate @Table(name = "gyms")
class Gym {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) Long id;
    @Column(nullable = false, unique = true, length = 63) String slug;
    @Column(nullable = false, length = 120) String name;
    @Column(nullable = false) boolean bookingsEnabled = true;
    @Column(nullable = false) boolean archived;
}

@MappedSuperclass
abstract class GymRecord {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) Long id;
    @Column(nullable = false, updatable = false) Long gymId;
}

@Entity @Table(name = "staff_accounts", uniqueConstraints = @UniqueConstraint(columnNames = {"gymId","username"}))
class Staff extends GymRecord {
    @Column(nullable = false, length = 48) String username;
    @Column(nullable = false, length = 120) String displayName;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 16) GymModels.Role role;
    @Column(nullable = false, length = 100) String passwordHash;
    boolean active = true;
}

@Entity @Table(name = "members", uniqueConstraints = @UniqueConstraint(columnNames = {"gymId","phoneKey"}))
class Member extends GymRecord {
    @Column(nullable = false, length = 120) String name;
    @Column(nullable = false, length = 32) String phone;
    @Column(nullable = false, length = 32) String phoneKey;
    @Column(length = 254) String email;
    @Column(length = 1200) String notes;
    boolean archived;
}

@Entity @Table(name = "membership_plans", indexes = @Index(columnList = "gymId"))
class Plan extends GymRecord {
    @Column(nullable = false, length = 100) String name;
    int durationDays;
    @Column(nullable = false, precision = 14, scale = 2) BigDecimal price;
    boolean active = true;
}

@Entity @Table(name = "memberships", indexes = @Index(columnList = "gymId,memberId"))
class Membership extends GymRecord {
    @Column(nullable = false, updatable = false) Long memberId;
    @Column(nullable = false, updatable = false) Long planId;
    @Column(nullable = false) LocalDate startDate;
    @Column(nullable = false) LocalDate endDate;
    @Column(nullable = false, precision = 14, scale = 2) BigDecimal price;
    @Column(nullable = false, precision = 14, scale = 2) BigDecimal paid = BigDecimal.ZERO;
    LocalDate frozenOn;
    boolean cancelled;
}

@Entity @Table(name = "payments", indexes = @Index(columnList = "gymId,paidAt"))
class Payment extends GymRecord {
    @Column(nullable = false, updatable = false) Long membershipId;
    @Column(nullable = false, updatable = false) Long memberId;
    @Column(nullable = false, precision = 14, scale = 2) BigDecimal amount;
    @Enumerated(EnumType.STRING) @JdbcTypeCode(SqlTypes.VARCHAR) @Column(nullable = false, length = 16) GymModels.PaymentMethod method;
    @Column(length = 1200) String notes;
    @Column(nullable = false) OffsetDateTime paidAt;
}

@Entity @Table(name = "check_ins", indexes = @Index(columnList = "gymId,visitDay"))
class CheckIn extends GymRecord {
    @Column(nullable = false, updatable = false) Long memberId;
    @Column(nullable = false) LocalDate visitDay;
    @Column(nullable = false) OffsetDateTime checkedInAt;
    @Column(nullable = false, length = 8) String method = "MANUAL";
    Long recordedById;
    OffsetDateTime voidedAt;
    Long voidedById;
    @Column(length = 300) String correctionReason;
}

@Entity @Table(name = "attendance_codes", uniqueConstraints = {
    @UniqueConstraint(columnNames = {"gymId","memberId"}), @UniqueConstraint(columnNames = {"gymId","tokenHash"})
})
class AttendanceCode extends GymRecord {
    @Column(nullable = false, updatable = false) Long memberId;
    @Column(nullable = false, length = 64) String tokenHash;
    @Column(nullable = false) Instant expiresAt;
    Instant consumedAt;
}

@Entity @Table(name = "gym_member_audit")
class GymMemberAudit extends GymRecord {
    @Column(nullable = false, updatable = false) Long memberId;
    @Column(nullable = false, updatable = false) Long actorStaffId;
    @Column(nullable = false, updatable = false, length = 24) String action;
    @Column(nullable = false, updatable = false) Instant occurredAt;
}

@Entity @Table(name = "platform_gym_audit")
class PlatformGymAudit extends GymRecord {
    @Column(nullable = false, updatable = false, length = 48) String actorUsername;
    @Column(nullable = false, updatable = false, length = 24) String action;
    @Column(nullable = false, updatable = false) Instant changedAt;
    @Column(updatable = false, length = 300) String reason;
}

@Entity @Table(name = "expenses", indexes = @Index(columnList = "gymId,expenseDate"))
class Expense extends GymRecord {
    @Column(nullable = false, length = 120) String title;
    @Column(nullable = false, length = 60) String category;
    @Column(nullable = false, precision = 14, scale = 2) BigDecimal amount;
    @Column(nullable = false) LocalDate expenseDate;
    @Column(length = 1200) String notes;
}

@Entity @Table(name = "gym_classes", indexes = @Index(columnList = "gymId,startsAt"))
class GymClass extends GymRecord {
    @Column(nullable = false, length = 120) String name;
    @Column(nullable = false, length = 120) String trainer;
    @Column(nullable = false) LocalDateTime startsAt;
    int capacity;
    boolean cancelled;
}

@Entity @Table(name = "class_bookings", uniqueConstraints = @UniqueConstraint(columnNames = {"gymId","classId","memberId"}))
class Booking extends GymRecord {
    @Column(nullable = false, updatable = false) Long classId;
    @Column(nullable = false, updatable = false) Long memberId;
}
