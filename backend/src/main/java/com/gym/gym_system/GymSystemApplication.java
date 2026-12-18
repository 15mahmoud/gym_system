package com.gym.gym_system;

import java.time.Clock;
import java.time.ZoneId;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;

@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class GymSystemApplication {
    public static void main(String[] args) {
        SpringApplication.run(GymSystemApplication.class, args);
    }

    @Bean
    PersistenceManagedTypes gymEntities() {
        return PersistenceManagedTypes.of(Gym.class.getName(), Staff.class.getName(), Member.class.getName(),
            Plan.class.getName(), Membership.class.getName(), Payment.class.getName(), CheckIn.class.getName(),
            Expense.class.getName(), GymClass.class.getName(), Booking.class.getName(), GymRecord.class.getName(),
            AttendanceCode.class.getName(), GymMemberAudit.class.getName(), PlatformGymAudit.class.getName(),
            SaaSSubscription.class.getName(), SaaSPlan.class.getName(), SaaSCharge.class.getName(),
            MemberPortalAccount.class.getName(), MemberPurchaseRequest.class.getName(),
            RenewalSettings.class.getName(), RenewalPreference.class.getName(), RenewalFollowUp.class.getName(), RenewalNotification.class.getName());
    }

    @Bean
    Clock gymClock(@Value("${gym.time-zone}") String timeZone) {
        return Clock.system(ZoneId.of(timeZone));
    }
}
