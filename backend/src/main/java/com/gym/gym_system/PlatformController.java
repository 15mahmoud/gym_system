package com.gym.gym_system;

import static com.gym.gym_system.PlatformModels.*;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/platform")
class PlatformController {
    private final PlatformBilling billing;
    PlatformController(PlatformBilling billing) { this.billing=billing; }
    @GetMapping("/plans") List<PlanView> plans() { return billing.plans(false); }
    @GetMapping("/payment-options") PaymentOptions options() { return billing.options(); }
    @GetMapping("/billing") BillingView billing(@AuthenticationPrincipal GymPrincipal principal) {
        return billing.billing(principal.gymId());
    }
    @PostMapping("/billing/checkout")
    PaymentView checkout(@AuthenticationPrincipal GymPrincipal principal,@RequestBody @Valid Checkout in) {
        return billing.checkout(principal.gymId(),in);
    }
    @GetMapping("/admin/dashboard") Dashboard dashboard() { return billing.dashboard(); }
    @GetMapping("/admin/gyms") List<GymView> gyms() { return billing.gyms(); }
    @PostMapping("/admin/gyms") @ResponseStatus(HttpStatus.CREATED)
    GymView createGym(@AuthenticationPrincipal PlatformPrincipal actor, @RequestBody @Valid GymModels.Register in) {
        return billing.createGym(actor, in);
    }
    @PostMapping("/admin/gyms/{slug}/{action:suspend|restore}")
    GymView suspend(@AuthenticationPrincipal PlatformPrincipal actor,@PathVariable String slug,@PathVariable String action) {
        return billing.suspend(actor,slug,action.equals("suspend"));
    }
    @PutMapping("/admin/gyms/{slug}")
    GymView editGym(@AuthenticationPrincipal PlatformPrincipal actor,@PathVariable String slug,@RequestBody @Valid GymEdit input) {
        return billing.editGym(actor,slug,input);
    }
    @PostMapping("/admin/gyms/{slug}/{action:archive|unarchive}")
    GymView archiveGym(@AuthenticationPrincipal PlatformPrincipal actor,@PathVariable String slug,@PathVariable String action,
                       @RequestBody @Valid GymArchive input) {
        return billing.archiveGym(actor,slug,action.equals("archive"),input);
    }
    @GetMapping("/admin/plans") List<PlanView> allPlans() { return billing.plans(true); }
    @PostMapping("/admin/plans") @ResponseStatus(HttpStatus.CREATED)
    PlanView createPlan(@RequestBody @Valid PlanInput in) { return billing.savePlan(null,in); }
    @PutMapping("/admin/plans/{id}")
    PlanView editPlan(@PathVariable long id,@RequestBody @Valid PlanInput in) { return billing.savePlan(id,in); }
    @PostMapping("/admin/payments/manual")
    PaymentView manual(@RequestBody @Valid ManualPayment in) { return billing.manual(in); }
    @GetMapping("/admin/payments") List<PaymentView> payments() { return billing.payments(); }
    @PostMapping("/admin/payments/{id}/{action:approve|reject}")
    PaymentView review(@PathVariable long id,@PathVariable String action) { return billing.review(id,action.equals("approve")); }
}
