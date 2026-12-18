package com.gym.gym_system;

import static com.gym.gym_system.MemberPortalModels.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service @Transactional(readOnly=true)
class MemberPortal {
    private final GymStore db;
    private final GymOperations gymOps;
    private final PlatformBilling platform;
    private final Clock clock;
    private final MemberSms sms;
    private final boolean passwordEnrollment;
    MemberPortal(GymStore db,GymOperations gymOps,PlatformBilling platform,Clock clock,MemberSms sms,
                 @Value("${gym.member.password-enabled:false}") boolean passwordEnrollment){
        this.db=db;this.gymOps=gymOps;this.platform=platform;this.clock=clock;this.sms=sms;this.passwordEnrollment=passwordEnrollment;
    }

    Gym publicRecord(String slug) {
        var gym=db.bySlug(slug);
        if(gym==null || gym.archived || !platform.gym(slug).canOperate()) throw ApiProblem.missing();
        return gym;
    }
    PublicGym publicGym(String slug,boolean requesterLocal) {
        var gym=publicRecord(slug);
        var plans=db.entityManager().createQuery("from Plan where gymId=:gym and active=true order by id",Plan.class)
           .setParameter("gym",gym.id).getResultStream().map(p->new PortalPlan(p.id,p.name,p.durationDays,p.price)).toList();
        return new PublicGym(gym.slug,gym.name,plans,passwordEnrollment,!passwordEnrollment && sms.available(requesterLocal),gym.bookingsEnabled);
    }
    static String normalize(String in) {
        var digits=new StringBuilder();
        for(int i=0;i<in.length();) {
            int c=in.codePointAt(i);i+=Character.charCount(c);
            if(Character.isDigit(c)) digits.append(Character.digit(c,10));
            else if(!Character.isWhitespace(c) && c!='-' && c!='+' && c!='(' && c!=')' && c!='.') throw ApiProblem.invalid("Enter a valid Egyptian mobile number.");
        }
        String n=digits.toString();
        if(n.startsWith("0020")) n=n.substring(4);
        else if(n.startsWith("20")) n=n.substring(2);
        else if(n.startsWith("0")) n=n.substring(1);
        if(!n.matches("1[0125][0-9]{8}")) throw ApiProblem.invalid("Enter a valid Egyptian mobile number.");
        return "+20"+n;
    }

    static String normalizedOrNull(String phone){
        try { return normalize(phone); } catch(ApiProblem e){return null;}
    }

    @Transactional
    Principal verified(MemberSms.Proof proof,String name) {
        db.lockGym(proof.gymId());
        var a=accountByPhone(proof.gymId(),proof.phone());
        if(a==null) {
            if(name==null || name.isBlank()) throw ApiProblem.invalid("Enter the name for your member account.");
            var candidates=historical(proof.gymId(),proof.phone());
            a=new MemberPortalAccount();a.phone=proof.phone();a.submittedName=name.strip();a.createdAt=clock.instant();
            if(candidates.isEmpty()) {
                var m=gymOps.createMember(proof.gymId(),new GymModels.MemberInput(a.submittedName,a.phone,null,null));
                a.memberId=m.id();a.status="ACTIVE";
            } else {
                a.proposedMemberId=candidates.size()==1?candidates.get(0).id:null;a.status="PENDING";
            }
            db.add(a,proof.gymId());
        }
        return new Principal(proof.gymId(),a.id,a.sessionVersion);
    }

    MemberSession session(Principal principal) {
        var a=account(principal);
        var gym=db.entityManager().find(Gym.class,principal.gymId());
        if(gym==null || gym.archived) throw ApiProblem.missing();
        Member m=a.memberId==null?null:db.get(Member.class,principal.gymId(),a.memberId);
        if(m!=null && (m.archived || !a.phone.equals(normalizedOrNull(m.phone)))) m=null;
        return new MemberSession(gym.slug,gym.name,m==null?null:m.id,m==null?a.submittedName:m.name,
            m!=null?"ACTIVE":"REJECTED".equals(a.status)?"REJECTED":"PENDING_REVIEW");
    }

    List<Link> links(long gym) {
        return db.all(MemberPortalAccount.class,gym).stream().filter(a->!a.status.equals("ACTIVE") && (a.recoveryTokenHash==null || a.enrollmentProofHash!=null))
            .map(MemberPortal::link).toList();
    }
    @Transactional
    Link reviewLink(GymPrincipal staff,long id,boolean approve,String reviewCode) {
        long gym=staff.gymId();
        db.lockGym(gym);
        var a=db.get(MemberPortalAccount.class,gym,id);
        if(approve && a.status.equals("ACTIVE") && a.memberId!=null) return link(a);
        if(!approve && a.status.equals("REJECTED")) return link(a);
        if(!a.status.equals("PENDING") && !(approve && a.status.equals("REJECTED"))) throw ApiProblem.missing();
        if(a.recoveryTokenHash!=null)
            throw ApiProblem.conflict("RECOVERY_PENDING","Ask the member to complete their new password link.");
        if(approve) {
            boolean enrollment=a.enrollmentProofHash!=null;
            if(enrollment && !MemberPasswords.validReviewCode(reviewCode,a.enrollmentProofHash))
                throw ApiProblem.conflict("ENROLLMENT_PROOF_REQUIRED","Check the enrollment code shown by the member.");
            var matches=historical(gym,a.phone);
            if(matches.size()>1 || matches.size()==1 && matches.get(0).archived || matches.isEmpty() && !enrollment)
                throw ApiProblem.conflict("LINK_AMBIGUOUS","Reconcile the existing phone record before confirming.");
            Member m;
            if(matches.isEmpty()) {
                var member=gymOps.createMember(gym,new GymModels.MemberInput(a.submittedName,a.phone,null,null));
                m=db.get(Member.class,gym,member.id());
            } else {
                m=matches.get(0);
            }
            var bound=db.entityManager().createQuery("select count(a) from MemberPortalAccount a where gymId=:gym and memberId=:member",Long.class)
                .setParameter("gym",gym).setParameter("member",m.id).getSingleResult();
            if(bound>0) throw ApiProblem.conflict("LINK_AMBIGUOUS","This record already has a portal account.");
            a.proposedMemberId=m.id;a.memberId=m.id;a.status="ACTIVE";a.enrollmentProofHash=null;
            MemberPasswords.audit(db,clock,staff,m.id,"PORTAL_LINK_APPROVED");
        } else a.status="REJECTED";
        return link(a);
    }

    List<MemberPortalModels.Membership> memberships(Principal actor) {
        var m=member(actor);
        var plans=db.<Plan>all(Plan.class,actor.gymId()).stream().collect(Collectors.toMap(p->p.id,p->p.name));
        return byMember(Membership.class,actor.gymId(),m.id).stream().map(s->
            new MemberPortalModels.Membership(s.id,s.planId,plans.getOrDefault(s.planId,""),s.startDate,s.endDate,
                membershipStatus(s),s.price,s.paid,s.price.subtract(s.paid))).toList();
    }
    List<PurchaseView> requests(Principal actor) {
        var m=member(actor);
        return byMember(MemberPurchaseRequest.class,actor.gymId(),m.id).stream().map(r->purchaseView(r,m)).toList();
    }
    List<PurchaseView> requests(long gym) {
        var names=db.all(Member.class,gym).stream().collect(Collectors.toMap(m->m.id,Function.identity()));
        return db.all(MemberPurchaseRequest.class,gym).stream().map(r->purchaseView(r,names.get(r.memberId))).toList();
    }
    @Transactional
    PurchaseView request(Principal actor,Purchase data) {
        long gym=actor.gymId();db.lockGym(gym);var m=member(actor);
        if(data.method()!=GymModels.PaymentMethod.CASH && data.method()!=GymModels.PaymentMethod.VODAFONE_CASH)
            throw ApiProblem.invalid("Select cash or Vodafone Cash paid outside the application.");
        String ref=data.reference()==null||data.reference().isBlank()?null:data.reference().strip();
        if(ref!=null && ref.replaceAll("[^0-9]","").length()>10)
            throw ApiProblem.invalid("Provide a short receipt label only, not a phone, card, or bank account number.");
        var existing=byMember(MemberPurchaseRequest.class,gym,m.id).stream().filter(r->r.status.equals("PENDING")).findFirst();
        if(existing.isPresent()) {
            var r=existing.get();
            if(r.planId.equals(data.planId()) && r.method.equals(data.method().name()) && Objects.equals(r.reference,ref)) return purchaseView(r,m);
            throw ApiProblem.conflict("ALREADY_PENDING","There is already an open request for this member.");
        }
        var plan=db.get(Plan.class,gym,data.planId());
        if(!plan.active) throw ApiProblem.missing();
        var r=new MemberPurchaseRequest();
        r.memberId=m.id;r.planId=plan.id;r.planName=plan.name;r.amount=plan.price;r.durationDays=plan.durationDays;
        r.method=data.method().name();r.reference=ref;r.status="PENDING";r.createdAt=clock.instant();
        return purchaseView(db.add(r,gym),m);
    }

    @Transactional
    PurchaseView reviewRequest(long gym,long id,boolean approve) {
        db.lockGym(gym);
        var r=db.get(MemberPurchaseRequest.class,gym,id);var m=db.get(Member.class,gym,r.memberId);
        String next=approve?"APPROVED":"REJECTED";
        if(r.status.equals(next)) return purchaseView(r,m);
        if(!r.status.equals("PENDING")) throw ApiProblem.conflict("REQUEST_CLOSED","This request has already been decided.");
        if(approve) {
            if(m.archived) throw ApiProblem.conflict("MEMBER_ARCHIVED","Restore the member before approving.");
            db.get(Plan.class,gym,r.planId);
            var existing=byMember(Membership.class,gym,m.id);
            if(existing.stream().anyMatch(s->!s.cancelled && s.frozenOn!=null))
                throw ApiProblem.conflict("MEMBERSHIP_OVERLAP","Resolve the member’s frozen subscription before approving.");
            LocalDate start=existing.stream().filter(s->!s.cancelled).map(s->s.endDate.plusDays(1))
                .filter(d->d.isAfter(LocalDate.now(clock))).max(Comparator.naturalOrder()).orElse(LocalDate.now(clock));
            var sub=new Membership();sub.memberId=m.id;sub.planId=r.planId;sub.price=r.amount;
            sub.startDate=start;sub.endDate=start.plusDays(r.durationDays-1L);
            db.add(sub,gym);
            if(r.amount.signum()>0) {
                var p=gymOps.recordPayment(gym,new GymModels.PaymentInput(sub.id,r.amount,GymModels.PaymentMethod.valueOf(r.method),
                    "Member portal request #"+r.id+(r.reference==null?"":" / "+r.reference)));
                r.paymentId=p.id();
            }
            r.membershipId=sub.id;
        }
        r.status=next;
        return purchaseView(r,m);
    }

    List<ClassItem> classes(Principal actor) {
        var m=member(actor);
        var myBookings=byMember(Booking.class,actor.gymId(),m.id).stream().collect(Collectors.toMap(b->b.classId,b->b.id));
        return gymOps.classes(actor.gymId()).stream().filter(c->!c.cancelled()&&c.startsAt().isAfter(LocalDateTime.now(clock)))
            .map(c->new ClassItem(c.id(),c.name(),c.trainer(),c.startsAt(),c.capacity(),c.booked(),myBookings.get(c.id()))).toList();
    }
    @Transactional
    BookingItem book(Principal actor,long id) {
        long gym=actor.gymId();db.lockGym(gym);var m=member(actor);
        var cl=db.get(GymClass.class,gym,id);
        LocalDate classDay=cl.startsAt.toLocalDate();
        if(byMember(Membership.class,gym,m.id).stream().noneMatch(s->!s.cancelled && s.frozenOn==null &&
              !classDay.isBefore(s.startDate) && !classDay.isAfter(s.endDate)))
            throw ApiProblem.conflict("NO_ACTIVE_MEMBERSHIP","A valid membership is required on the class date.");
        var b=gymOps.book(gym,id,m.id);
        return new BookingItem(b.id(),id);
    }
    @Transactional
    void unbook(Principal actor,long id,long booking) {
        long gym=actor.gymId();db.lockGym(gym);var m=member(actor);
        var b=db.get(Booking.class,gym,booking);
        var cl=db.get(GymClass.class,gym,id);
        if(!b.memberId.equals(m.id) || !b.classId.equals(id)) throw ApiProblem.missing();
        if(!cl.startsAt.isAfter(LocalDateTime.now(clock))) throw ApiProblem.conflict("CLASS_CLOSED","This class has already started.");
        gymOps.unbook(gym,id,booking);
    }

    private MemberPortalAccount account(Principal p) {
        var gym=db.entityManager().find(Gym.class,p.gymId());
        if(gym==null || gym.archived) throw ApiProblem.missing();
        var a=db.get(MemberPortalAccount.class,p.gymId(),p.accountId());
        if(a.sessionVersion!=p.sessionVersion())
            throw new ApiProblem(HttpStatus.UNAUTHORIZED,"UNAUTHENTICATED","Please sign in again.");
        return a;
    }
    Member activeMember(Principal p) {return member(p);}
    private Member member(Principal p) {
        var a=account(p);
        if(!"ACTIVE".equals(a.status)||a.memberId==null)
            throw new ApiProblem(HttpStatus.FORBIDDEN,"LINK_PENDING","Ask your gym to review your existing member record.");
        var m=db.get(Member.class,p.gymId(),a.memberId);
        if(m.archived || !a.phone.equals(normalizedOrNull(m.phone))) throw new ApiProblem(HttpStatus.FORBIDDEN,"LINK_PENDING","Ask your gym to review your member account.");
        return m;
    }
    MemberPortalAccount accountByPhone(long gym,String phone) {
        return db.entityManager().createQuery("from MemberPortalAccount where gymId=:gym and phone=:phone",MemberPortalAccount.class)
            .setParameter("gym",gym).setParameter("phone",phone).getResultStream().findFirst().orElse(null);
    }
    List<Member> historical(long gym,String phone) {
        String local=phone.substring(3),international=phone.substring(1);
        return db.entityManager().createQuery("from Member where gymId=:gym and phoneKey in :keys",Member.class)
            .setParameter("gym",gym).setParameter("keys",Set.of("0"+local,local,international,"00"+international)).getResultList();
    }
    private <T extends GymRecord> List<T> byMember(Class<T> type,long gym,long member) {
        return db.entityManager().createQuery("from "+type.getSimpleName()+" where gymId=:gym and memberId=:member order by id desc",type)
            .setParameter("gym",gym).setParameter("member",member).getResultList();
    }
    private String membershipStatus(Membership s) {
        var today=LocalDate.now(clock);
        return s.cancelled?"CANCELLED":s.frozenOn!=null?"FROZEN":today.isBefore(s.startDate)?"UPCOMING":today.isAfter(s.endDate)?"EXPIRED":"ACTIVE";
    }
    private static Link link(MemberPortalAccount a) {return new Link(a.id,a.submittedName,a.phone,a.proposedMemberId,a.status,a.createdAt,a.enrollmentProofHash!=null);}
    private static PurchaseView purchaseView(MemberPurchaseRequest r,Member m) {
        return new PurchaseView(r.id,r.memberId,m==null?"":m.name,r.planId,r.planName,r.amount,r.method,r.reference,r.status,r.createdAt);
    }
}
