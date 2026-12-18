package com.gym.gym_system;

import static com.gym.gym_system.MemberPortalModels.*;
import jakarta.servlet.http.*;
import jakarta.validation.Valid;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.web.bind.annotation.*;

@RestController @RequestMapping("/api/member")
class MemberPortalController {
    private static final String CHALLENGE_BROWSER="orbit.member.challenge.browser";
    private final MemberPortal portal;
    private final MemberSms sms;
    private final MemberPasswords passwords;
    private final AuthThrottle throttle;
    private final HttpSessionSecurityContextRepository contexts;
    private final CookieCsrfTokenRepository csrf;
    private final SecurityBoundary boundary;
    MemberPortalController(MemberPortal portal,MemberSms sms,MemberPasswords passwords,AuthThrottle throttle,
                           MemberPortalSecurity.MemberContexts ctx,CookieCsrfTokenRepository csrf,SecurityBoundary boundary){
        this.portal=portal;this.sms=sms;this.passwords=passwords;this.throttle=throttle;
        this.contexts=ctx.delegate;this.csrf=csrf;this.boundary=boundary;
    }
    @GetMapping("/gyms/{slug}") PublicGym gym(@PathVariable String slug,HttpServletRequest req){
        return portal.publicGym(slug,SecurityBoundary.local(req));
    }

    @PostMapping("/gyms/{slug}/auth/register") @ResponseStatus(HttpStatus.ACCEPTED)
    RegistrationReceipt register(@PathVariable String slug,@RequestBody @Valid Registration in,
                                 HttpServletRequest req,HttpServletResponse res) {
        passwords.requireEnabled();
        throttle.check("member-enrollment-ip",boundary.clientIp(req),30,900);
        throttle.check("member-enrollment-phone",slug+":"+MemberPortal.normalize(in.phone()),4,900);
        res.setHeader("Cache-Control","no-store");
        return passwords.register(slug,in);
    }

    @PostMapping("/gyms/{slug}/auth/login")
    MemberSession login(@PathVariable String slug,@RequestBody @Valid PasswordLogin in,
                        HttpServletRequest req,HttpServletResponse res) {
        passwords.requireEnabled();
        throttle.check("member-login-ip",boundary.clientIp(req),180,60);
        throttle.check("member-login-phone",slug+":"+MemberPortal.normalize(in.phone()),8,600);
        return signIn(passwords.login(slug,in),req,res);
    }

    @PostMapping("/gyms/{slug}/auth/recover") @ResponseStatus(HttpStatus.NO_CONTENT)
    void recover(@PathVariable String slug,@RequestBody @Valid Recovery in,HttpServletRequest req,
                 HttpServletResponse res) {
        passwords.requireEnabled();
        throttle.check("member-recovery-ip",boundary.clientIp(req),20,900);
        passwords.recover(slug,in);
        var session=req.getSession(false);
        if(session!=null) req.changeSessionId();
        contexts.saveContext(SecurityContextHolder.createEmptyContext(),req,res);
        SecurityContextHolder.clearContext();
        csrf.saveToken(null,req,res);
        res.setHeader("Cache-Control","no-store");
    }

    @PostMapping("/gyms/{slug}/auth/start")
    Map<String,Object> begin(@PathVariable String slug,@RequestBody @Valid Start in,HttpServletRequest req){
        passwords.requireSmsMode();
        var gym=portal.publicRecord(slug);
        var session=req.getSession();
        String browser;
        synchronized(session) {
            browser=(String)session.getAttribute(CHALLENGE_BROWSER);
            if(browser==null){ browser=UUID.randomUUID().toString(); session.setAttribute(CHALLENGE_BROWSER,browser); }
        }
        var result=sms.begin(new MemberSms.Proof(gym.id,gym.slug,MemberPortal.normalize(in.phone()),browser),boundary.clientIp(req),SecurityBoundary.local(req));
        return result.demoCode()==null ? Map.of("challengeId",result.challengeId(),"expiresInSeconds",result.expiresInSeconds()) :
            Map.of("challengeId",result.challengeId(),"expiresInSeconds",result.expiresInSeconds(),"demoCode",result.demoCode());
    }
    @PostMapping("/gyms/{slug}/auth/verify")
    MemberSession verify(@PathVariable String slug,@RequestBody @Valid Verify in,HttpServletRequest req,HttpServletResponse res) {
        passwords.requireSmsMode();
        var sess=req.getSession(false);
        String browser=sess==null?null:(String)sess.getAttribute(CHALLENGE_BROWSER);
        if(browser==null) throw new ApiProblem(HttpStatus.UNAUTHORIZED,"INVALID_OTP","The verification code is invalid or expired.");
        var p=portal.verified(sms.verify(in.challengeId(),in.code(),slug,browser,boundary.clientIp(req),SecurityBoundary.local(req)),in.name());
        return signIn(p,req,res);
    }

    private MemberSession signIn(Principal p,HttpServletRequest req,HttpServletResponse res) {
        var confirmed=portal.session(p);
        var sess=req.getSession();
        req.changeSessionId();
        sess.removeAttribute(CHALLENGE_BROWSER);
        var context=SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(p,null,List.of(new SimpleGrantedAuthority("ROLE_PORTAL_MEMBER"))));
        SecurityContextHolder.setContext(context);
        contexts.saveContext(context,req,res);
        csrf.saveToken(null,req,res);
        res.setHeader("Cache-Control","no-store");
        return confirmed;
    }
    @GetMapping("/auth/me")
    MemberSession session(@AuthenticationPrincipal Principal p){return portal.session(p);}
    @PostMapping("/auth/logout") @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout(HttpServletRequest req,HttpServletResponse res) {
        var sess=req.getSession(false);
        if(sess!=null){ sess.removeAttribute(CHALLENGE_BROWSER); req.changeSessionId(); }
        contexts.saveContext(SecurityContextHolder.createEmptyContext(),req,res);
        SecurityContextHolder.clearContext();
        csrf.saveToken(null,req,res);
    }

    @GetMapping("/memberships")
    List<MemberPortalModels.Membership> memberships(@AuthenticationPrincipal Principal p){return portal.memberships(p);}
    @GetMapping("/requests")
    List<PurchaseView> requests(@AuthenticationPrincipal Principal p){return portal.requests(p);}
    @PostMapping("/requests")
    PurchaseView submit(@AuthenticationPrincipal Principal p,@RequestBody @Valid Purchase in){return portal.request(p,in);}
    @GetMapping("/classes")
    List<ClassItem> classes(@AuthenticationPrincipal Principal p){return portal.classes(p);}
    @PostMapping("/classes/{id}/bookings")
    BookingItem book(@AuthenticationPrincipal Principal p,@PathVariable long id){return portal.book(p,id);}
    @DeleteMapping("/classes/{id}/bookings/{booking}") @ResponseStatus(HttpStatus.NO_CONTENT)
    void unbook(@AuthenticationPrincipal Principal p,@PathVariable long id,@PathVariable long booking){portal.unbook(p,id,booking);}


}

@RestController @RequestMapping("/api/member-staff")
class MemberPortalStaffController {
    private final MemberPortal portal;
    private final MemberPasswords passwords;
    private final AuthThrottle throttle;
    MemberPortalStaffController(MemberPortal portal,MemberPasswords passwords,AuthThrottle throttle){
        this.portal=portal;this.passwords=passwords;this.throttle=throttle;
    }
    @GetMapping("/links") List<Link> links(@AuthenticationPrincipal GymPrincipal p){return portal.links(p.gymId());}
    @PostMapping("/links/{id}/{action:approve|reject}")
    Link reviewLink(@AuthenticationPrincipal GymPrincipal p,@PathVariable long id,@PathVariable String action,
                    @RequestBody(required=false) @Valid Review in){
        throttle.check("member-review",p.gymId()+":"+p.staffId(),120,900);
        return portal.reviewLink(p,id,action.equals("approve"),in==null?null:in.reviewCode());
    }
    @PostMapping("/accounts/{memberId}/recovery")
    RecoveryGrant recovery(@AuthenticationPrincipal GymPrincipal p,@PathVariable long memberId,HttpServletResponse res){
        throttle.check("member-staff-recovery",p.gymId()+":"+p.staffId(),20,900);
        res.setHeader("Cache-Control","no-store");
        return passwords.issue(p,memberId);
    }
    @GetMapping("/requests") List<PurchaseView> requests(@AuthenticationPrincipal GymPrincipal p){return portal.requests(p.gymId());}
    @PostMapping("/requests/{id}/{action:approve|reject}")
    PurchaseView review(@AuthenticationPrincipal GymPrincipal p,@PathVariable long id,@PathVariable String action){
        return portal.reviewRequest(p.gymId(),id,action.equals("approve"));
    }
}
