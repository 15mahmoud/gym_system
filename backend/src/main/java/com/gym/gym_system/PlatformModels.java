package com.gym.gym_system;

import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.List;

final class PlatformModels {
    enum Period { MONTHLY, YEARLY }
    enum Method { CARD, WALLET, BANK_TRANSFER, CASH, VODAFONE_CASH }
    enum PaymentStatus { PAID, PENDING, REJECTED }
    enum Status { TRIAL, ACTIVE, EXPIRED, SUSPENDED, LEGACY }
    record PlanView(Long id, String nameAr, String nameEn, String descriptionAr, String descriptionEn,
                    BigDecimal monthlyPrice, BigDecimal yearlyPrice, boolean active) {}
    record PlanInput(@NotBlank @Size(max=100) String nameAr, @NotBlank @Size(max=100) String nameEn,
                     @NotNull @Size(max=500) String descriptionAr, @NotNull @Size(max=500) String descriptionEn,
                     @NotNull @DecimalMin("0.01") @Digits(integer=12,fraction=2) BigDecimal monthlyPrice,
                     @NotNull @DecimalMin("0.01") @Digits(integer=12,fraction=2) BigDecimal yearlyPrice, @NotNull Boolean active) {}
    record Checkout(@NotNull @Positive Long planId, @NotNull Period period, @NotNull Method method,
                    @Pattern(regexp="[A-Za-z0-9 ._/-]{0,60}") String reference,
                    @NotBlank @Size(max=80) @Pattern(regexp="[A-Za-z0-9._-]+") String requestId) {}
    record ManualPayment(@NotBlank @Size(max=63) @Pattern(regexp="[a-z0-9]+(?:-[a-z0-9]+)*") String gymSlug,
                         @NotNull @Positive Long planId, @NotNull Period period, @NotNull Method method,
                         @Pattern(regexp="[A-Za-z0-9 ._/-]{0,60}") String reference,
                         @NotBlank @Size(max=80) @Pattern(regexp="[A-Za-z0-9._-]+") String requestId) {}
    record PaymentView(Long id, String gymSlug, String gymName, Long planId, String planNameAr, String planNameEn,
                       Period period, Method method, PaymentStatus status, BigDecimal amount, String reference,
                       Instant createdAt, Instant reviewedAt) {}
    record BillingView(Status status, Long planId, Period period, LocalDate trialEndsOn, LocalDate paidThrough,
                       boolean suspended, boolean canOperate, List<PaymentView> payments) {}
    record GymView(String gymSlug, String gymName, Status status, Long planId, LocalDate trialEndsOn,
                   LocalDate paidThrough, boolean suspended, boolean canOperate, boolean archived) {}
    record GymEdit(@NotBlank @Size(max=120) String name) {}
    record GymArchive(@NotBlank @Size(max=300) String reason) {}
    record Dashboard(long gyms, long trials, long active, long expired, long suspended, long pendingTransfers, BigDecimal revenueThisMonth) {}
    record PaymentOptions(boolean demo, List<Method> methods) {}
    record AdminLogin(@NotBlank @Size(max=48) String username, @NotBlank @Size(max=72) String password,
                      @Pattern(regexp="[0-9]{6}") String totp) {}
    record AdminView(String username, String displayName, String role) {}
    private PlatformModels() {}
}
