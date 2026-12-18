package com.gym.gym_system;

import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.List;
import java.io.Serializable;

final class MemberPortalModels {
    record Start(@NotBlank @Size(max=40) String phone) {}
    record Verify(@NotBlank @Size(max=40) String challengeId,
                  @NotBlank @Pattern(regexp="[0-9]{4,10}") String code, @Size(max=120) String name) {}
    record PortalPlan(Long id,String name,int durationDays,BigDecimal price) {}
    record PublicGym(String gymSlug,String gymName,List<PortalPlan> plans) {}
    record MemberSession(String gymSlug,String gymName,Long memberId,String name,String linkStatus) {}
    record Principal(long gymId,long accountId) implements Serializable {}
    record Purchase(@NotNull @Positive Long planId,@NotNull GymModels.PaymentMethod method,
                    @Pattern(regexp="[A-Za-z0-9 ._/-]{0,60}") String reference) {}
    record PurchaseView(Long id,Long memberId,String memberName,Long planId,String planName,BigDecimal amount,
                        String method,String reference,String status,Instant createdAt) {}
    record Link(Long id,String name,String phone,Long memberId,String status,Instant createdAt) {}
    record Membership(Long id,Long planId,String planName,LocalDate startDate,LocalDate endDate,String status,
                      BigDecimal price,BigDecimal paid,BigDecimal balance) {}
    record ClassItem(Long id,String name,String trainer,LocalDateTime startsAt,int capacity,long booked,Long myBookingId) {}
    record BookingItem(Long id,Long classId) {}
    private MemberPortalModels() {}
}
