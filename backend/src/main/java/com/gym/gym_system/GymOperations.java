package com.gym.gym_system;

import static com.gym.gym_system.GymModels.*;
import static com.gym.gym_system.GymModels.MembershipStatus.*;

import java.math.BigDecimal;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
class GymOperations {
    private final GymStore db;
    private final Clock clock;
    GymOperations(GymStore db, Clock clock) { this.db = db; this.clock = clock; }

    List<MemberView> members(long gym) { return views(Member.class, gym, GymOperations::view); }

    @Transactional
    MemberView createMember(long gym, MemberInput data) {
        db.lockGym(gym);
        Member m = new Member();
        setMember(gym, m, data);
        return view(db.add(m, gym));
    }

    @Transactional
    MemberView editMember(GymPrincipal actor, long id, MemberInput data) {
        long gym = actor.gymId();
        db.lockGym(gym);
        Member m = db.get(Member.class, gym, id);
        setMember(gym, m, data);
        memberAudit(actor, m.id, "EDIT");
        return view(m);
    }

    @Transactional
    MemberView archiveMember(GymPrincipal actor, long id, boolean archived) {
        long gym = actor.gymId();
        db.lockGym(gym);
        Member m = db.get(Member.class, gym, id);
        if (m.archived == archived) return view(m);
        m.archived = archived;
        if (archived) {
            revokeVisitCode(gym, m.id);
            db.entityManager().createQuery("""
                update MemberPortalAccount set sessionVersion=sessionVersion+1,recoveryTokenHash=null,recoveryExpiresAt=null
                where gymId=:gym and (memberId=:member or proposedMemberId=:member)
                """).setParameter("gym",gym).setParameter("member",m.id).executeUpdate();
        }
        memberAudit(actor, m.id, archived ? "ARCHIVE" : "RESTORE");
        return view(m);
    }

    private void memberAudit(GymPrincipal actor, long member, String action) {
        db.appendMemberAudit(actor.gymId(),member,actor.staffId(),action,clock.instant());
    }

    private void revokeVisitCode(long gym, long member) {
        db.entityManager().createQuery("update AttendanceCode set expiresAt=:now where gymId=:gym and memberId=:member")
            .setParameter("now", clock.instant()).setParameter("gym", gym).setParameter("member", member).executeUpdate();
    }

    private void setMember(long gym, Member m, MemberInput d) {
        StringBuilder digits = new StringBuilder();
        d.phone().codePoints().filter(Character::isDigit).forEach(c -> digits.append(Character.digit(c, 10)));
        String phoneKey = digits.toString();
        if (phoneKey.length() < 6 || phoneKey.length() > 16) throw ApiProblem.invalid("Enter a valid phone number.");
        var query = db.entityManager().createQuery("from Member m where m.gymId = :gym and m.phoneKey = :phone", Member.class);
        boolean duplicate = query.setParameter("gym", gym).setParameter("phone", phoneKey).getResultStream()
            .anyMatch(s -> !Objects.equals(m.id, s.id));
        if (duplicate) throw ApiProblem.conflict("MEMBER_PHONE_EXISTS", "A member already has this phone number.");
        if (m.id!=null && !Objects.equals(MemberPortal.normalizedOrNull(m.phone),MemberPortal.normalizedOrNull(d.phone()))) {
            revokeVisitCode(gym, m.id);
            db.entityManager().createQuery("""
                update MemberPortalAccount set memberId=null, proposedMemberId=null, status='REJECTED',
                    sessionVersion=sessionVersion+1,recoveryTokenHash=null,recoveryExpiresAt=null
                where gymId=:gym and memberId=:member
                """).setParameter("gym",gym).setParameter("member",m.id).executeUpdate();
        }
        m.phone = d.phone().strip();
        m.phoneKey = phoneKey;
        m.name = d.name().strip();
        m.email = text(d.email());
        m.notes = text(d.notes());
    }

    List<PlanView> plans(long gym) { return views(Plan.class, gym, GymOperations::view); }

    @Transactional
    PlanView createPlan(long gym, PlanInput d) {
        db.lockGym(gym);
        Plan p = new Plan();
        setPlan(p, d);
        return view(db.add(p, gym));
    }

    @Transactional
    PlanView editPlan(long gym, long id, PlanInput d) {
        db.lockGym(gym);
        Plan p = db.get(Plan.class, gym, id);
        setPlan(p, d);
        return view(p);
    }

    private static void setPlan(Plan p, PlanInput d) {
        p.name = d.name().strip();
        p.durationDays = d.durationDays();
        p.price = d.price();
        if (d.active() != null) p.active = d.active();
    }

    List<MembershipView> memberships(long gym) { return views(Membership.class, gym, this::view); }

    @Transactional
    MembershipView sell(long gym, MembershipInput d) {
        db.lockGym(gym);
        Member m = activeMember(gym, d.memberId());
        Plan p = db.get(Plan.class, gym, d.planId());
        if (!p.active) throw ApiProblem.conflict("PLAN_INACTIVE", "This plan is no longer accepting memberships.");
        var s = new Membership();
        s.memberId = m.id;
        s.planId = p.id;
        s.startDate = validateDate(d.startDate());
        s.endDate = s.startDate.plusDays(p.durationDays - 1L);
        ensureNoOverlap(gym, s, s.endDate);
        s.price = p.price;
        return view(db.add(s, gym));
    }

    @Transactional
    MembershipView membershipAction(long gym, long id, String action) {
        db.lockGym(gym);
        Membership s = db.get(Membership.class, gym, id);
        var status = status(s);
        LocalDate today = today();
        switch (action) {
            case "freeze" -> {
                if (status != ACTIVE) throw state("Only an active membership can be frozen.");
                s.frozenOn = today;
            }
            case "resume" -> {
                if (status != FROZEN) throw state("This membership is not frozen.");
                activeMember(gym, s.memberId);
                long daysPaused = ChronoUnit.DAYS.between(s.frozenOn, today);
                LocalDate revisedEnd = s.endDate.plusDays(Math.max(0, daysPaused));
                ensureNoOverlap(gym, s, revisedEnd);
                s.endDate = revisedEnd;
                s.frozenOn = null;
            }
            case "cancel" -> {
                if (status == CANCELLED) return view(s);
                if (status == EXPIRED) throw state("This membership already expired.");
                s.cancelled = true;
                s.frozenOn = null;
            }
            default -> throw ApiProblem.missing();
        }
        return view(s);
    }

    private void ensureNoOverlap(long gym, Membership subject, LocalDate end) {
        boolean overlaps = db.entityManager().createQuery("""
             from Membership s where s.gymId = :gym and s.memberId = :member and s.cancelled = false
                 and s.startDate <= :end and s.endDate >= :start
             """, Membership.class)
            .setParameter("gym", gym).setParameter("member", subject.memberId)
            .setParameter("start", subject.startDate).setParameter("end", end).getResultStream()
            .anyMatch(s -> !Objects.equals(subject.id, s.id));
        if (overlaps) throw ApiProblem.conflict("MEMBERSHIP_OVERLAP", "These dates overlap another membership for this member.");
    }

    List<PaymentView> payments(long gym) { return views(Payment.class, gym, GymOperations::view); }

    @Transactional
    PaymentView recordPayment(long gym, PaymentInput data) {
        db.lockGym(gym);
        Membership s = db.get(Membership.class, gym, data.membershipId());
        if (s.cancelled) throw state("Payments cannot be recorded for a cancelled membership.");
        BigDecimal updated = s.paid.add(data.amount());
        if (updated.compareTo(s.price) > 0) throw ApiProblem.conflict("OVERPAYMENT", "The payment exceeds this membership's balance.");
        Payment p = new Payment();
        p.membershipId = s.id;
        p.memberId = s.memberId;
        p.amount = data.amount();
        p.method = data.method();
        p.notes = text(data.notes());
        p.paidAt = OffsetDateTime.now(clock);
        s.paid = updated;
        return view(db.add(p, gym));
    }

    List<CheckInView> checkIns(long gym) { return views(CheckIn.class, gym, GymOperations::view); }

    @Transactional
    CheckInView checkIn(GymPrincipal actor, long id, String method) {
        long gym = actor.gymId();
        db.lockGym(gym);
        var m = activeMember(gym, id);
        LocalDate today = today();
        requireCoverage(gym, m.id, today, "This member has no active membership today.");
        long sameDay = db.entityManager().createQuery("""
            select count(c) from CheckIn c where c.gymId = :gym and c.memberId = :member and c.visitDay = :today and c.voidedAt is null
            """, Long.class).setParameter("gym", gym).setParameter("member", m.id).setParameter("today", today).getSingleResult();
        if (sameDay != 0) throw ApiProblem.conflict("ALREADY_CHECKED_IN", "This member has already checked in today.");
        CheckIn c = new CheckIn();
        c.memberId = m.id;
        c.visitDay = today;
        c.checkedInAt = OffsetDateTime.now(clock);
        c.recordedById = actor.staffId();
        c.method = method;
        return view(db.add(c, gym));
    }

    @Transactional
    CheckInView voidCheckIn(GymPrincipal actor, long id, Correction correction) {
        long gym = actor.gymId();
        db.lockGym(gym);
        CheckIn c = db.get(CheckIn.class, gym, id);
        if (c.voidedAt == null) {
            c.voidedAt = OffsetDateTime.now(clock);
            c.voidedById = actor.staffId();
            c.correctionReason = correction.reason().strip();
        }
        return view(c);
    }

    void requireCoverage(long gym, long member, LocalDate date, String message) {
        long eligible = db.entityManager().createQuery("""
            select count(s) from Membership s where s.gymId = :gym and s.memberId = :member and s.cancelled = false
              and s.frozenOn is null and s.startDate <= :date and s.endDate >= :date
            """, Long.class).setParameter("gym", gym).setParameter("member", member).setParameter("date", date).getSingleResult();
        if (eligible == 0) throw ApiProblem.conflict("NO_ACTIVE_MEMBERSHIP", message);
    }

    GymSettings settings(long gym) {
        var row = db.entityManager().find(Gym.class, gym);
        if (row == null) throw ApiProblem.missing();
        return new GymSettings(row.bookingsEnabled);
    }

    @Transactional
    GymSettings settings(long gym, GymSettings input) {
        db.lockGym(gym);
        var row = db.entityManager().find(Gym.class, gym);
        if (row.bookingsEnabled && !input.bookingsEnabled()) {
            long pending = db.entityManager().createQuery("""
                select count(b) from Booking b, GymClass c where b.gymId=:gym and c.gymId=:gym
                    and c.id=b.classId and c.cancelled=false and c.startsAt>:now
                """, Long.class).setParameter("gym", gym).setParameter("now", LocalDateTime.now(clock)).getSingleResult();
            if (pending > 0) throw ApiProblem.conflict("BOOKINGS_OUTSTANDING",
                "Resolve upcoming class bookings before disabling the bookings feature.");
        }
        row.bookingsEnabled = input.bookingsEnabled();
        return new GymSettings(row.bookingsEnabled);
    }

    private void requireBookings(long gym) {
        if (!settings(gym).bookingsEnabled())
            throw ApiProblem.conflict("BOOKINGS_DISABLED", "Class bookings are disabled for this gym.");
    }

    List<ExpenseView> expenses(long gym) { return views(Expense.class, gym, GymOperations::view); }

    @Transactional
    ExpenseView recordExpense(long gym, ExpenseInput data) {
        db.lockGym(gym);
        Expense e = new Expense();
        e.title = data.title().strip();
        e.category = data.category().strip();
        e.amount = data.amount();
        e.expenseDate = validateDate(data.date());
        if (e.expenseDate.isAfter(today())) throw ApiProblem.invalid("An expense date cannot be in the future.");
        e.notes = text(data.notes());
        return view(db.add(e, gym));
    }

    List<ClassView> classes(long gym) {
        if (!settings(gym).bookingsEnabled()) return List.of();
        var counts = db.all(Booking.class, gym).stream().collect(Collectors.groupingBy(b -> b.classId, Collectors.counting()));
        return db.all(GymClass.class, gym).stream().sorted(Comparator.comparing(c -> c.startsAt))
            .map(c -> view(c, counts.getOrDefault(c.id, 0L))).toList();
    }

    @Transactional
    ClassView saveClass(long gym, Long id, ClassInput d) {
        db.lockGym(gym);
        requireBookings(gym);
        GymClass c = id == null ? new GymClass() : db.get(GymClass.class, gym, id);
        if (c.cancelled) throw closed();
        if (c.startsAt != null && !c.startsAt.isAfter(LocalDateTime.now(clock))) throw closed();
        validateDate(d.startsAt().toLocalDate());
        if (!d.startsAt().isAfter(LocalDateTime.now(clock))) throw ApiProblem.invalid("Choose a class date and time in the future.");
        long booked = id == null ? 0 : bookingsFor(gym, c.id).size();
        if (d.capacity() < booked) throw ApiProblem.conflict("CLASS_FULL", "Capacity cannot be lower than the number of bookings.");
        c.name = d.name().strip();
        c.trainer = d.trainer().strip();
        c.startsAt = d.startsAt();
        c.capacity = d.capacity();
        if (id == null) db.add(c, gym);
        return view(c, booked);
    }

    @Transactional
    ClassView cancelClass(long gym, long id) {
        db.lockGym(gym);
        var c = db.get(GymClass.class, gym, id);
        if (!c.cancelled && !c.startsAt.isAfter(LocalDateTime.now(clock))) throw closed();
        c.cancelled = true;
        return view(c, bookingsFor(gym, id).size());
    }

    List<BookingView> bookings(long gym, long classId) {
        db.get(GymClass.class, gym, classId);
        return bookingsFor(gym, classId).stream().map(GymOperations::view).toList();
    }

    @Transactional
    BookingView book(long gym, long classId, long memberId) {
        db.lockGym(gym);
        requireBookings(gym);
        GymClass c = db.get(GymClass.class, gym, classId);
        Member m = activeMember(gym, memberId);
        if (c.cancelled || !c.startsAt.isAfter(LocalDateTime.now(clock))) throw closed();
        requireCoverage(gym, memberId, c.startsAt.toLocalDate(), "A valid membership is required on the class date.");
        var existing = bookingsFor(gym, classId);
        if (existing.stream().anyMatch(b -> b.memberId.equals(m.id)))
            throw ApiProblem.conflict("ALREADY_BOOKED", "This member already has a booking.");
        if (existing.size() >= c.capacity) throw ApiProblem.conflict("CLASS_FULL", "This class is full.");
        var b = new Booking();
        b.classId = c.id;
        b.memberId = m.id;
        return view(db.add(b, gym));
    }

    @Transactional
    void unbook(long gym, long classId, long id) {
        db.lockGym(gym);
        GymClass c = db.get(GymClass.class, gym, classId);
        Booking b = db.get(Booking.class, gym, id);
        if (!b.classId.equals(c.id)) throw ApiProblem.missing();
        db.entityManager().remove(b);
    }

    private List<Booking> bookingsFor(long gym, long id) {
        return db.entityManager().createQuery("from Booking b where b.gymId = :gym and b.classId = :classId order by b.id", Booking.class)
            .setParameter("gym", gym).setParameter("classId", id).getResultList();
    }

    DashboardView dashboard(long gym, boolean owner) {
        var people = db.all(Member.class, gym).stream().filter(m -> !m.archived).map(m -> m.id).collect(Collectors.toSet());
        var active = db.all(Membership.class, gym).stream()
            .filter(s -> people.contains(s.memberId) && status(s) == ACTIVE).toList();
        LocalDate today = today();
        var expiring = active.stream().filter(s -> !s.endDate.isAfter(today.plusDays(7)))
            .sorted(Comparator.comparing(s -> s.endDate)).map(this::view).toList();
        long visits = db.entityManager().createQuery("select count(c) from CheckIn c where c.gymId = :gym and c.visitDay = :today and c.voidedAt is null", Long.class)
            .setParameter("gym", gym).setParameter("today", today).getSingleResult();
        if (!owner) return new DashboardView(people.size(), active.size(), visits, null, null, expiring, List.of());
        LocalDate monthStart = today.withDayOfMonth(1);
        OffsetDateTime historyStart = (monthStart.isBefore(today.minusDays(6)) ? monthStart : today.minusDays(6))
            .atStartOfDay(clock.getZone()).toOffsetDateTime();
        List<Payment> history = db.entityManager().createQuery("from Payment p where p.gymId = :gym and p.paidAt >= :start", Payment.class)
            .setParameter("gym", gym).setParameter("start", historyStart).getResultList();
        var daily = new HashMap<LocalDate, BigDecimal>();
        for (Payment p : history) {
            LocalDate date = p.paidAt.atZoneSameInstant(clock.getZone()).toLocalDate();
            daily.merge(date, p.amount, BigDecimal::add);
        }
        var recent = IntStream.rangeClosed(0, 6).mapToObj(i -> today.minusDays(6L - i))
            .map(date -> new MoneyDay(date, daily.getOrDefault(date, BigDecimal.ZERO))).toList();
        var revenue = daily.entrySet().stream().filter(e -> !e.getKey().isBefore(monthStart) && !e.getKey().isAfter(today))
            .map(Map.Entry::getValue).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal outgoing = db.entityManager().createQuery("""
            select sum(e.amount) from Expense e where e.gymId = :gym and e.expenseDate between :start and :today
            """, BigDecimal.class).setParameter("gym", gym).setParameter("start", monthStart).setParameter("today", today).getSingleResult();
        return new DashboardView(people.size(), active.size(), visits, revenue, outgoing == null ? BigDecimal.ZERO : outgoing, expiring, recent);
    }

    private Member activeMember(long gym, long id) {
        var m = db.get(Member.class, gym, id);
        if (m.archived) throw ApiProblem.conflict("MEMBER_ARCHIVED", "Restore this member before continuing.");
        return m;
    }
    private ApiProblem state(String message) { return ApiProblem.conflict("INVALID_MEMBERSHIP_STATE", message); }
    private ApiProblem closed() { return ApiProblem.conflict("CLASS_CLOSED", "This class has started or was cancelled."); }
    private LocalDate today() { return LocalDate.now(clock); }
    private static LocalDate validateDate(LocalDate date) {
        if (date.getYear() < 2000 || date.getYear() > 2200) throw ApiProblem.invalid("Choose a date between 2000 and 2200.");
        return date;
    }
    private static String text(String value) { return value == null ? "" : value.strip(); }
    private <T extends GymRecord, V> List<V> views(Class<T> type, long gym, Function<T,V> map) {
        return db.all(type, gym).stream().map(map).toList();
    }
    private MembershipStatus status(Membership s) {
        if (s.cancelled) return CANCELLED;
        if (s.frozenOn != null) return FROZEN;
        if (today().isBefore(s.startDate)) return UPCOMING;
        if (today().isAfter(s.endDate)) return EXPIRED;
        return ACTIVE;
    }
    private MembershipView view(Membership s) {
        return new MembershipView(s.id, s.memberId, s.planId, s.startDate, s.endDate, status(s), s.price, s.paid, s.price.subtract(s.paid));
    }
    private static MemberView view(Member m) { return new MemberView(m.id, m.name, m.phone, m.email, m.notes, m.archived); }
    private static PlanView view(Plan p) { return new PlanView(p.id, p.name, p.durationDays, p.price, p.active); }
    private static PaymentView view(Payment p) { return new PaymentView(p.id, p.membershipId, p.memberId, p.amount, p.method, p.notes, p.paidAt); }
    private static CheckInView view(CheckIn c) { return new CheckInView(c.id, c.memberId, c.checkedInAt, c.method, c.voidedAt, c.correctionReason); }
    private static ExpenseView view(Expense e) { return new ExpenseView(e.id, e.title, e.category, e.amount, e.expenseDate, e.notes); }
    private static ClassView view(GymClass c, long booked) { return new ClassView(c.id, c.name, c.trainer, c.startsAt, c.capacity, booked, c.cancelled); }
    private static BookingView view(Booking b) { return new BookingView(b.id, b.memberId); }
}
