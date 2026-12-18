package com.gym.gym_system;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;

@Entity @Table(name="member_portal_accounts",uniqueConstraints={
    @UniqueConstraint(columnNames={"gymId","phone"}),@UniqueConstraint(columnNames={"gymId","memberId"})})
class MemberPortalAccount extends GymRecord {
    @Column(nullable=false,length=20) String phone;
    @Column(nullable=false,length=120) String submittedName;
    Long memberId;
    Long proposedMemberId;
    @Column(nullable=false,length=16) String status;
    @Column(nullable=false) Instant createdAt;
    @Column(length=72) String passwordHash;
    @Column(length=64) String enrollmentProofHash;
    @Column(length=64) String recoveryTokenHash;
    Instant recoveryExpiresAt;
    @Column(nullable=false) long sessionVersion;
}

@Entity @Table(name="member_purchase_requests",indexes=@Index(columnList="gymId,memberId"))
class MemberPurchaseRequest extends GymRecord {
    @Column(nullable=false) Long memberId;
    @Column(nullable=false) Long planId;
    @Column(nullable=false,length=120) String planName;
    @Column(nullable=false,precision=14,scale=2) BigDecimal amount;
    int durationDays;
    @Column(nullable=false,length=24) String method;
    @Column(length=60) String reference;
    @Column(nullable=false,length=16) String status;
    @Column(nullable=false) Instant createdAt;
    Long membershipId;
    Long paymentId;
}
