package com.gym.gym_system;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

final class RenewalModels {
    record Dashboard(LocalDate asOf,int windowDays,Counts counts,List<Row> items) {}
    record Counts(int expiring,int expired,int pending,int renewed) {}
    record Row(long membershipId,long memberId,String memberName,String phone,LocalDate endDate,
               String status,Instant lastContactAt,boolean reminderOptIn) {}
    record Settings(@NotNull Boolean enabled,@NotNull @Min(1) @Max(14) Integer daysBefore,@NotNull Boolean notifyOnExpiry) {}
    record Preference(@NotNull Boolean renewalOptIn) {}
    record Contact(Instant lastContactAt) {}
    record Notice(long id,String kind,LocalDate endDate,Instant createdAt,Instant readAt) {}
    record Read(Instant readAt) {}
    private RenewalModels() {}
}
