package com.gym.gym_system;

import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;

@Entity
@Table(name="renewal_settings")
class RenewalSettings {
    @Id Long gymId;
    @Column(nullable=false) boolean enabled;
    @Column(nullable=false) int daysBefore;
    @Column(nullable=false) boolean notifyOnExpiry;
}

@Entity
@Table(name="renewal_preferences", uniqueConstraints=@UniqueConstraint(columnNames={"gymId","memberId"}))
class RenewalPreference extends GymRecord {
    @Column(nullable=false,updatable=false) Long memberId;
    @Column(nullable=false) boolean enabled;
    @Column(nullable=false) Instant updatedAt;
}

@Entity
@Table(name="renewal_followups", uniqueConstraints=@UniqueConstraint(columnNames={"gymId","membershipId"}))
class RenewalFollowUp extends GymRecord {
    @Column(nullable=false,updatable=false) Long memberId;
    @Column(nullable=false,updatable=false) Long membershipId;
    @Column(nullable=false) Instant updatedAt;
}

@Entity
@Table(name="renewal_notifications", uniqueConstraints={
    @UniqueConstraint(columnNames={"gymId","membershipId","rule","scheduledFor"}),
    @UniqueConstraint(columnNames={"gymId","membershipId","rule","expiresOn"})},
    indexes=@Index(columnList="gymId,memberId,createdAt"))
class RenewalNotification extends GymRecord {
    @Column(nullable=false,updatable=false) Long memberId;
    @Column(nullable=false,updatable=false) Long membershipId;
    @Column(nullable=false,length=24,updatable=false) String rule;
    @Column(nullable=false,updatable=false) LocalDate scheduledFor;
    @Column(nullable=false,updatable=false) LocalDate expiresOn;
    @Column(nullable=false,updatable=false) Instant createdAt;
    Instant readAt;
}
