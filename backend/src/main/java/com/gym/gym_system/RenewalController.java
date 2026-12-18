package com.gym.gym_system;

import static com.gym.gym_system.RenewalModels.*;

import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/renewals")
class RenewalController {
    private final RenewalService renewals;
    RenewalController(RenewalService renewals){this.renewals=renewals;}

    @GetMapping
    Dashboard dashboard(@AuthenticationPrincipal GymPrincipal actor){
        return renewals.dashboard(actor.gymId());
    }

    @PostMapping("/{membershipId}/contacted")
    Contact contacted(@AuthenticationPrincipal GymPrincipal actor,@PathVariable long membershipId){
        return renewals.markContacted(actor.gymId(),membershipId);
    }

    @GetMapping("/settings")
    Settings settings(@AuthenticationPrincipal GymPrincipal actor){return renewals.settings(actor.gymId());}

    @PutMapping("/settings")
    Settings settings(@AuthenticationPrincipal GymPrincipal actor,@Valid @RequestBody Settings in){
        if(actor.role()!=GymModels.Role.OWNER)
            throw new ApiProblem(HttpStatus.FORBIDDEN,"FORBIDDEN","Only a gym owner can edit renewal reminder settings.");
        return renewals.settings(actor.gymId(),in);
    }
}

@RestController
@RequestMapping("/api/member/notifications")
class RenewalInboxController {
    private final RenewalService renewals;
    RenewalInboxController(RenewalService renewals){this.renewals=renewals;}

    @GetMapping
    List<Notice> inbox(@AuthenticationPrincipal MemberPortalModels.Principal actor){return renewals.inbox(actor);}

    @PostMapping("/refresh")
    List<Notice> refresh(@AuthenticationPrincipal MemberPortalModels.Principal actor){return renewals.refreshInbox(actor);}

    @GetMapping("/preferences")
    Preference preference(@AuthenticationPrincipal MemberPortalModels.Principal actor){
        return renewals.preference(actor);
    }

    @PutMapping("/preferences")
    Preference preference(@AuthenticationPrincipal MemberPortalModels.Principal actor,@Valid @RequestBody Preference in){
        return renewals.preference(actor,in);
    }

    @PostMapping("/{id}/read")
    Read read(@AuthenticationPrincipal MemberPortalModels.Principal actor,@PathVariable long id){
        return renewals.read(actor,id);
    }
}
