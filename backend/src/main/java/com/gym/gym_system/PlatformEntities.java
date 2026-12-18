package com.gym.gym_system;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

@Entity @Table(name="saas_subscriptions")
class SaaSSubscription {
    @Id Long gymId;
    LocalDate trialEndsOn;
    LocalDate paidThrough;
    Long planId;
    @Column(length=16) String billingPeriod;
    boolean suspended;
    boolean legacy;
}

@Entity @Table(name="saas_plans")
class SaaSPlan {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) Long id;
    @Column(nullable=false, length=100) String nameAr;
    @Column(nullable=false, length=100) String nameEn;
    @Column(nullable=false, length=500) String descriptionAr;
    @Column(nullable=false, length=500) String descriptionEn;
    @Column(nullable=false, precision=14, scale=2) BigDecimal monthlyPrice;
    @Column(nullable=false, precision=14, scale=2) BigDecimal annualPrice;
    boolean active;
}

@Entity @Table(name="saas_charges", uniqueConstraints=@UniqueConstraint(columnNames={"gymId","requestKey"}),
 indexes=@Index(columnList="gymId"))
class SaaSCharge extends GymRecord {
    @Column(nullable=false, length=80) String requestKey;
    @Column(nullable=false) Long planId;
    @Column(nullable=false, length=100) String planNameAr;
    @Column(nullable=false, length=100) String planNameEn;
    @Column(nullable=false, precision=14, scale=2) BigDecimal amount;
    @Column(nullable=false, length=16) String billingPeriod;
    @Column(nullable=false, length=24) String method;
    @Column(nullable=false, length=24) String status;
    @Column(length=100) String reference;
    @Column(nullable=false) Instant createdAt;
    Instant reviewedAt;
    LocalDate periodStartsOn;
    LocalDate periodEndsOn;
}
