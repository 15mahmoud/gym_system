package com.gym.gym_system;

import static com.gym.gym_system.GymModels.*;

import java.math.BigDecimal;
import java.time.*;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnProperty(name = "gym.demo", havingValue = "true")
class DemoData implements ApplicationRunner {
    private final GymStore db;
    private final GymAccounts accounts;
    private final Clock clock;
    private final String bind;

    DemoData(GymStore db, GymAccounts accounts, Clock clock, @Value("${server.address}") String bind) {
        this.db = db;
        this.accounts = accounts;
        this.clock = clock;
        this.bind = bind;
    }

    @Override @Transactional
    public void run(ApplicationArguments args) {
        if (!List.of("127.0.0.1", "localhost", "::1").contains(bind))
            throw new IllegalStateException("GymDesk demo mode must bind to a loopback address.");
        seed("iron-house", "Iron House", "Omar Khaled", 12,
            List.of("Mariam Adel","Kareem Mostafa","Nour Ahmed","Youssef Tarek","Salma Hany","Ahmed Nabil",
                "Hana Mahmoud","Ali Sameh","Nada Ashraf","Hossam Amr","Farah Sherif","Mazen Samir"));
        seed("pulse-studio", "Pulse Studio", "Dina Hassan", 23,
            List.of("Layla Ibrahim","Adam Fawzy","Yasmin Adel","Hassan Omar","Yara Sami"));
    }

    private void seed(String slug, String name, String owner, int phoneBase, List<String> names) {
        if (db.bySlug(slug) != null) return;
        Gym gym = accounts.makeGym(slug, name);
        accounts.makeStaff(gym.id, "owner", owner, Role.OWNER, "GymDeskOwner!2026");
        accounts.makeStaff(gym.id, "reception", "Front Desk", Role.RECEPTION, "GymDeskDesk!2026");
        var plans = List.of(
            plan(gym.id, "Monthly Access", 30, 650),
            plan(gym.id, "Quarterly Plus", 90, 1700),
            plan(gym.id, "Weekly Pass", 7, 220));
        LocalDate today = LocalDate.now(clock);
        LocalTime localNow = LocalTime.now(clock);
        List<Member> members = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) {
            var person = new Member();
            person.name = names.get(i);
            // Deliberately non-dialable example numbers and reserved example domain.
            person.phone = "000" + phoneBase + "%06d".formatted(i + 1);
            person.phoneKey = person.phone;
            person.email = "member" + (i+1) + "@example.com";
            person.notes = "";
            members.add(db.add(person, gym.id));
            if (i >= names.size()-1) continue;
            Plan plan = plans.get(i % plans.size());
            var membership = new Membership();
            membership.memberId = person.id;
            membership.planId = plan.id;
            membership.startDate = today.minusDays(Math.max(0, plan.durationDays - (i % 6) - 2L));
            membership.endDate = membership.startDate.plusDays(plan.durationDays - 1L);
            membership.price = plan.price;
            membership.paid = i % 4 == 2 ? plan.price.divide(BigDecimal.TWO) : plan.price;
            db.add(membership, gym.id);
            var payment = new Payment();
            payment.membershipId = membership.id;
            payment.memberId = person.id;
            payment.amount = membership.paid;
            payment.method = PaymentMethod.values()[i % 3];
            payment.paidAt = today.minusDays(Math.min(i % 7, java.time.temporal.ChronoUnit.DAYS.between(membership.startDate,today)))
                .atTime(localNow.minusMinutes(i*17L)).atZone(clock.getZone()).toOffsetDateTime();
            payment.notes = "";
            db.add(payment, gym.id);
            if (i < Math.min(5, names.size()-1)) {
                var c = new CheckIn();
                c.memberId = person.id;
                c.visitDay = today;
                c.checkedInAt = OffsetDateTime.now(clock).minusMinutes(i*9L);
                if (c.checkedInAt.toLocalDate().equals(today)) db.add(c, gym.id);
            }
        }
        for (int i=0; i<3; i++) {
            var gymClass = new GymClass();
            gymClass.name = List.of("Strength Circuit", "Mobility Flow", "Boxing Basics").get(i);
            gymClass.trainer = List.of("Mona", "Samir", "Farida").get(i);
            gymClass.startsAt = today.plusDays(i+1L).atTime(17+i, 30);
            gymClass.capacity = 10 + i;
            db.add(gymClass, gym.id);
            for (int j=0; j<Math.min(members.size(),3-i); j++) {
                var booking = new Booking(); booking.classId = gymClass.id; booking.memberId = members.get(j).id;
                db.add(booking, gym.id);
            }
        }
        var e = new Expense();
        e.title = "Cleaning supplies";
        e.category = "Operations";
        e.amount = BigDecimal.valueOf(400 + phoneBase);
        e.expenseDate = today;
        e.notes = "";
        db.add(e, gym.id);
    }

    private Plan plan(long gym, String name, int days, int price) {
        var plan = new Plan();
        plan.name = name;
        plan.durationDays = days;
        plan.price = BigDecimal.valueOf(price);
        return db.add(plan, gym);
    }
}
