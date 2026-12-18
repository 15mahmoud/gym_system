package com.gym.gym_system;

import static com.gym.gym_system.GymModels.*;

import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class GymController {
    private final GymOperations ops;
    private final GymAccounts accounts;
    GymController(GymOperations ops, GymAccounts accounts) { this.ops = ops; this.accounts = accounts; }

    @GetMapping("/dashboard")
    DashboardView dashboard(@AuthenticationPrincipal GymPrincipal actor) {
        return ops.dashboard(actor.gymId(), actor.role() == Role.OWNER);
    }

    @GetMapping("/members")
    List<MemberView> members(@AuthenticationPrincipal GymPrincipal actor) { return ops.members(actor.gymId()); }
    @PostMapping("/members") @ResponseStatus(HttpStatus.CREATED)
    MemberView createMember(@AuthenticationPrincipal GymPrincipal actor, @Valid @RequestBody MemberInput data) {
        return ops.createMember(actor.gymId(), data);
    }
    @PutMapping("/members/{id}")
    MemberView editMember(@AuthenticationPrincipal GymPrincipal actor, @PathVariable long id, @Valid @RequestBody MemberInput data) {
        return ops.editMember(actor, id, data);
    }
    @PostMapping("/members/{id}/archive")
    MemberView archive(@AuthenticationPrincipal GymPrincipal actor, @PathVariable long id) { return ops.archiveMember(actor, id, true); }
    @PostMapping("/members/{id}/restore")
    MemberView restore(@AuthenticationPrincipal GymPrincipal actor, @PathVariable long id) { return ops.archiveMember(actor, id, false); }

    @GetMapping("/plans")
    List<PlanView> plans(@AuthenticationPrincipal GymPrincipal actor) { return ops.plans(actor.gymId()); }
    @PostMapping("/plans") @ResponseStatus(HttpStatus.CREATED)
    PlanView createPlan(@AuthenticationPrincipal GymPrincipal actor, @Valid @RequestBody PlanInput data) { return ops.createPlan(actor.gymId(), data); }
    @PutMapping("/plans/{id}")
    PlanView editPlan(@AuthenticationPrincipal GymPrincipal actor, @PathVariable long id, @Valid @RequestBody PlanInput data) {
        return ops.editPlan(actor.gymId(), id, data);
    }

    @GetMapping("/memberships")
    List<MembershipView> memberships(@AuthenticationPrincipal GymPrincipal actor) { return ops.memberships(actor.gymId()); }
    @PostMapping("/memberships") @ResponseStatus(HttpStatus.CREATED)
    MembershipView sell(@AuthenticationPrincipal GymPrincipal actor, @Valid @RequestBody MembershipInput data) { return ops.sell(actor.gymId(), data); }
    @PostMapping("/memberships/{id}/{action:freeze|resume|cancel}")
    MembershipView membershipAction(@AuthenticationPrincipal GymPrincipal actor, @PathVariable long id, @PathVariable String action) {
        return ops.membershipAction(actor.gymId(), id, action);
    }

    @GetMapping("/payments")
    List<PaymentView> payments(@AuthenticationPrincipal GymPrincipal actor) { return ops.payments(actor.gymId()); }
    @PostMapping("/payments") @ResponseStatus(HttpStatus.CREATED)
    PaymentView recordPayment(@AuthenticationPrincipal GymPrincipal actor, @Valid @RequestBody PaymentInput data) { return ops.recordPayment(actor.gymId(), data); }

    @GetMapping("/check-ins")
    List<CheckInView> checkIns(@AuthenticationPrincipal GymPrincipal actor) { return ops.checkIns(actor.gymId()); }
    @PostMapping("/check-ins") @ResponseStatus(HttpStatus.CREATED)
    CheckInView checkIn(@AuthenticationPrincipal GymPrincipal actor, @Valid @RequestBody MemberReference data) {
        return ops.checkIn(actor, data.memberId(),"MANUAL");
    }

    @PostMapping("/check-ins/{id}/void")
    CheckInView voidCheckIn(@AuthenticationPrincipal GymPrincipal actor, @PathVariable long id, @Valid @RequestBody Correction correction) {
        return ops.voidCheckIn(actor, id, correction);
    }

    @GetMapping("/gym-settings")
    GymSettings settings(@AuthenticationPrincipal GymPrincipal actor) { return ops.settings(actor.gymId()); }
    @PutMapping("/gym-settings")
    GymSettings settings(@AuthenticationPrincipal GymPrincipal actor, @Valid @RequestBody GymSettings input) {
        return ops.settings(actor.gymId(), input);
    }

    @GetMapping("/expenses")
    List<ExpenseView> expenses(@AuthenticationPrincipal GymPrincipal actor) { return ops.expenses(actor.gymId()); }
    @PostMapping("/expenses") @ResponseStatus(HttpStatus.CREATED)
    ExpenseView recordExpense(@AuthenticationPrincipal GymPrincipal actor, @Valid @RequestBody ExpenseInput data) { return ops.recordExpense(actor.gymId(), data); }

    @GetMapping("/classes")
    List<ClassView> classes(@AuthenticationPrincipal GymPrincipal actor) { return ops.classes(actor.gymId()); }
    @PostMapping("/classes") @ResponseStatus(HttpStatus.CREATED)
    ClassView createClass(@AuthenticationPrincipal GymPrincipal actor, @Valid @RequestBody ClassInput data) { return ops.saveClass(actor.gymId(), null, data); }
    @PutMapping("/classes/{id}")
    ClassView editClass(@AuthenticationPrincipal GymPrincipal actor, @PathVariable long id, @Valid @RequestBody ClassInput data) {
        return ops.saveClass(actor.gymId(), id, data);
    }
    @PostMapping("/classes/{id}/cancel")
    ClassView cancelClass(@AuthenticationPrincipal GymPrincipal actor, @PathVariable long id) { return ops.cancelClass(actor.gymId(), id); }
    @GetMapping("/classes/{id}/bookings")
    List<BookingView> bookings(@AuthenticationPrincipal GymPrincipal actor, @PathVariable long id) { return ops.bookings(actor.gymId(), id); }
    @PostMapping("/classes/{id}/bookings") @ResponseStatus(HttpStatus.CREATED)
    BookingView book(@AuthenticationPrincipal GymPrincipal actor, @PathVariable long id, @Valid @RequestBody MemberReference data) {
        return ops.book(actor.gymId(), id, data.memberId());
    }
    @DeleteMapping("/classes/{id}/bookings/{bookingId}") @ResponseStatus(HttpStatus.NO_CONTENT)
    void unbook(@AuthenticationPrincipal GymPrincipal actor, @PathVariable long id, @PathVariable long bookingId) {
        ops.unbook(actor.gymId(), id, bookingId);
    }

    @GetMapping("/staff")
    List<StaffView> staff(@AuthenticationPrincipal GymPrincipal actor) { return accounts.staff(actor.gymId()); }
    @PostMapping("/staff") @ResponseStatus(HttpStatus.CREATED)
    StaffView createStaff(@AuthenticationPrincipal GymPrincipal actor, @Valid @RequestBody StaffInput data) { return accounts.addStaff(actor.gymId(), data); }
    @PutMapping("/staff/{id}")
    StaffView updateStaff(@AuthenticationPrincipal GymPrincipal actor, @PathVariable long id, @Valid @RequestBody StaffUpdate data) {
        return accounts.changeStaff(actor.gymId(), id, data);
    }
}
