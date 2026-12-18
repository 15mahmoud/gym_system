package com.gym.gym_system;

import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.List;

final class GymModels {
    enum Role { OWNER, RECEPTION }
    enum PaymentMethod { CASH, CARD, TRANSFER, VODAFONE_CASH }
    enum MembershipStatus { ACTIVE, UPCOMING, EXPIRED, FROZEN, CANCELLED }
    record ErrorBody(String message, String code) {}
    record SessionView(String username, Role role, String displayName, String gymSlug, String gymName) {}
    record Login(@NotBlank @Size(max=63) String gymSlug, @NotBlank @Size(max=48) String username, @NotBlank @Size(max=72) String password) {}
    record Register(@NotBlank @Size(max=120) String gymName, @NotBlank @Pattern(regexp="[a-z0-9]+(?:-[a-z0-9]+)*") @Size(min=3,max=63) String gymSlug,
        @NotBlank @Pattern(regexp="[A-Za-z0-9._-]+") @Size(min=3,max=48) String username, @NotBlank @Size(max=120) String displayName,
        @NotBlank @Size(min=10,max=72) String password) {}
    record MemberInput(@NotBlank @Size(max=120) String name, @NotBlank @Size(max=32) @Pattern(regexp="[+\\p{Nd}() .-]+") String phone,
        @Email @Size(max=254) String email, @Size(max=1200) String notes) {}
    record MemberView(Long id, String name, String phone, String email, String notes, boolean archived) {}
    record PlanInput(@NotBlank @Size(max=100) String name, @NotNull @Min(1) @Max(3650) Integer durationDays,
        @NotNull @DecimalMin("0") @Digits(integer=12,fraction=2) BigDecimal price, Boolean active) {}
    record PlanView(Long id, String name, int durationDays, BigDecimal price, boolean active) {}
    record MembershipInput(@NotNull @Positive Long memberId, @NotNull @Positive Long planId, @NotNull LocalDate startDate) {}
    record MembershipView(Long id, Long memberId, Long planId, LocalDate startDate, LocalDate endDate, MembershipStatus status, BigDecimal price, BigDecimal paid, BigDecimal balance) {}
    record PaymentInput(@NotNull @Positive Long membershipId, @NotNull @DecimalMin("0.01") @Digits(integer=12,fraction=2) BigDecimal amount,
        @NotNull PaymentMethod method, @Size(max=1200) String notes) {}
    record PaymentView(Long id, Long membershipId, Long memberId, BigDecimal amount, PaymentMethod method, String notes, OffsetDateTime paidAt) {}
    record MemberReference(@NotNull @Positive Long memberId) {}
    record CheckInView(Long id, Long memberId, OffsetDateTime checkedInAt, String method, OffsetDateTime voidedAt, String correctionReason) {}
    record GymSettings(@NotNull Boolean bookingsEnabled) {}
    record VisitCode(String token, Instant expiresAt) {}
    record VisitScan(@NotBlank @Pattern(regexp="[A-Za-z0-9_-]{43}") String token) {}
    record Correction(@NotBlank @Size(max=300) String reason) {}
    record ExpenseInput(@NotBlank @Size(max=120) String title, @NotBlank @Size(max=60) String category,
        @NotNull @DecimalMin("0.01") @Digits(integer=12,fraction=2) BigDecimal amount, @NotNull LocalDate date, @Size(max=1200) String notes) {}
    record ExpenseView(Long id, String title, String category, BigDecimal amount, LocalDate date, String notes) {}
    record ClassInput(@NotBlank @Size(max=120) String name, @NotBlank @Size(max=120) String trainer, @NotNull LocalDateTime startsAt,
        @NotNull @Min(1) @Max(1000) Integer capacity) {}
    record ClassView(Long id, String name, String trainer, LocalDateTime startsAt, int capacity, long booked, boolean cancelled) {}
    record BookingView(Long id, Long memberId) {}
    record MoneyDay(LocalDate date, BigDecimal amount) {}
    record DashboardView(long members, long activeMemberships, long checkInsToday, BigDecimal revenueThisMonth, BigDecimal expensesThisMonth,
        List<MembershipView> expiringSoon, List<MoneyDay> paymentsByDay) {}
    record StaffInput(@NotBlank @Pattern(regexp="[A-Za-z0-9._-]+") @Size(min=3,max=48) String username, @NotBlank @Size(max=120) String displayName,
        @NotNull Role role, @NotBlank @Size(min=10,max=72) String password) {}
    record StaffUpdate(@NotBlank @Size(max=120) String displayName, @NotNull Role role, @NotNull Boolean active,
        @Size(min=10,max=72) String password) {}
    record StaffView(Long id, String username, String displayName, Role role, boolean active) {}
    private GymModels() {}
}
