package com.gym.gym_system;

import static com.gym.gym_system.PlatformModels.*;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly=true)
class PlatformBilling {
    private final GymStore store;
    private final GymAccounts accounts;
    private final Clock clock;
    final boolean demo;
    private final boolean simulation;
    PlatformBilling(GymStore store, GymAccounts accounts, Clock clock, @Value("${gym.demo}") boolean demo,
                    @Value("${gym.payment.allow-simulation:false}") boolean allowSimulation) {
        this.store=store; this.accounts=accounts; this.clock=clock; this.demo=demo; this.simulation=demo && allowSimulation;
    }

    PaymentOptions options() { return new PaymentOptions(simulation, simulation ? List.of(Method.CARD, Method.WALLET, Method.BANK_TRANSFER) : List.of()); }
    List<PlanView> plans(boolean all) {
        return store.entityManager().createQuery("from SaaSPlan where active = true or :all = true order by id", SaaSPlan.class)
            .setParameter("all", all).getResultStream().map(PlatformBilling::planView).toList();
    }
    @Transactional
    PlanView savePlan(Long id, PlanInput in) {
        var em=store.entityManager();
        var plan=id==null ? new SaaSPlan() : em.find(SaaSPlan.class,id);
        if(plan==null) throw ApiProblem.missing();
        plan.nameAr=in.nameAr().strip(); plan.nameEn=in.nameEn().strip();
        plan.descriptionAr=in.descriptionAr().strip(); plan.descriptionEn=in.descriptionEn().strip();
        plan.monthlyPrice=in.monthlyPrice(); plan.annualPrice=in.yearlyPrice(); plan.active=in.active();
        if(id==null) em.persist(plan);
        return planView(plan);
    }
    @Transactional
    void seedPlans() {
        if (!demo || store.entityManager().createQuery("select count(p) from SaaSPlan p",Long.class).getSingleResult()!=0) return;
        savePlan(null,new PlanInput("أساسي","Starter","إدارة الأعضاء والاشتراكات والحضور","Manage members, memberships and attendance.",
            BigDecimal.valueOf(499),BigDecimal.valueOf(4990),true));
        savePlan(null,new PlanInput("احترافي","Pro","إدارة الجيم بالكامل مع المدفوعات والحصص والفريق","Gym operations, payments, classes and staff tools.",
            BigDecimal.valueOf(899),BigDecimal.valueOf(8990),true));
    }

    BillingView billing(long gymId) {
        Gym gym=store.entityManager().find(Gym.class,gymId);
        if (gym == null) throw ApiProblem.missing();
        var s=findSubscription(gymId);
        Status status=gym.archived ? Status.SUSPENDED : status(s);
        return new BillingView(status,s==null?null:s.planId,s==null||s.billingPeriod==null?null:Period.valueOf(s.billingPeriod),
            s==null?null:s.trialEndsOn,s==null?null:s.paidThrough,status==Status.SUSPENDED,canOperate(status),
            store.all(SaaSCharge.class,gymId).stream().map(c->paymentView(gym,c)).toList());
    }

    @Transactional
    PaymentView checkout(long gymId, Checkout in) {
        if (!simulation) throw new ApiProblem(HttpStatus.SERVICE_UNAVAILABLE,"PAYMENT_UNAVAILABLE","No payment provider is configured.");
        if (in.method()==Method.CASH || in.method()==Method.VODAFONE_CASH)
            throw ApiProblem.invalid("Only a platform operator can record an offline payment.");
        if (in.method()!=Method.BANK_TRANSFER && in.reference()!=null && !in.reference().isBlank())
            throw ApiProblem.invalid("Only a fictional transfer reference can be provided for a bank transfer.");
        return charge(gymId,in.planId(),in.period(),in.method(),in.reference(),in.requestId());
    }

    @Transactional
    PaymentView manual(ManualPayment in) {
        if(in.method()!=Method.CASH && in.method()!=Method.VODAFONE_CASH)
            throw ApiProblem.invalid("Record only confirmed cash or Vodafone Cash received outside NadiOrbit.");
        Gym gym=store.bySlug(in.gymSlug());
        if(gym==null) throw ApiProblem.missing();
        return charge(gym.id,in.planId(),in.period(),in.method(),in.reference(),in.requestId());
    }

    private PaymentView charge(long gymId,Long planId,Period period,Method method,String reference,String requestId) {
        String ref=reference==null || reference.isBlank() ? null : reference.strip();
        if (ref!=null && ref.replaceAll("[^0-9]","").length()>10)
            throw ApiProblem.invalid("Use only a short receipt reference; never enter card or bank details.");
        Gym gym=store.lockGymForBilling(gymId);
        if (gym.archived) throw ApiProblem.conflict("GYM_ARCHIVED","Restore this gym before recording a platform payment.");
        var em=store.entityManager();
        SaaSCharge existing=em.createQuery("from SaaSCharge where gymId=:gym and requestKey=:request",SaaSCharge.class)
            .setParameter("gym",gymId).setParameter("request",requestId).getResultStream().findFirst().orElse(null);
        if(existing!=null) {
            if (!existing.planId.equals(planId) || !existing.billingPeriod.equals(period.name())
                || !existing.method.equals(method.name()) || !Objects.equals(existing.reference,ref))
                throw ApiProblem.conflict("IDEMPOTENCY_CONFLICT","This request ID already belongs to a different checkout.");
            return paymentView(gym,existing);
        }
        SaaSPlan plan=em.find(SaaSPlan.class,planId);
        if (plan==null || !plan.active) throw ApiProblem.missing();
        var charge=new SaaSCharge();
        charge.requestKey=requestId; charge.planId=plan.id; charge.planNameAr=plan.nameAr; charge.planNameEn=plan.nameEn;
        charge.amount=period==Period.MONTHLY?plan.monthlyPrice:plan.annualPrice;
        charge.billingPeriod=period.name(); charge.method=method.name(); charge.reference=ref;
        charge.createdAt=clock.instant();
        charge.status=PaymentStatus.PENDING.name();
        if (method!=Method.BANK_TRANSFER) pay(gymId,charge);
        return paymentView(gym,store.add(charge,gymId));
    }

    List<PaymentView> payments() {
        var gyms=allGyms().stream().collect(Collectors.toMap(g->g.id,Function.identity()));
        return store.entityManager().createQuery("from SaaSCharge order by id desc",SaaSCharge.class)
            .getResultStream().map(c->paymentView(gyms.get(c.gymId),c)).toList();
    }
    @Transactional
    PaymentView review(long id, boolean approve) {
        if (!simulation) throw new ApiProblem(HttpStatus.SERVICE_UNAVAILABLE,"PAYMENT_UNAVAILABLE","No payment provider is configured.");
        var em=store.entityManager();
        Long gymId=em.createQuery("select gymId from SaaSCharge where id=:id",Long.class)
            .setParameter("id",id).getResultStream().findFirst().orElseThrow(ApiProblem::missing);
        Gym gym=store.lockGymForBilling(gymId);
        var charge=store.get(SaaSCharge.class,gymId,id);
        if (!charge.method.equals(Method.BANK_TRANSFER.name()) || !charge.status.equals(PaymentStatus.PENDING.name()))
            throw ApiProblem.conflict("PAYMENT_NOT_PENDING","Only pending bank transfers can be reviewed.");
        if(approve) pay(gymId,charge);
        else {
            charge.status=PaymentStatus.REJECTED.name();
            charge.reviewedAt=clock.instant();
        }
        return paymentView(gym,charge);
    }

    private void pay(long gymId,SaaSCharge charge) {
        var s=subscription(gymId);
        LocalDate start=LocalDate.now(clock);
        if(s.paidThrough!=null && !s.paidThrough.isBefore(start)) start=s.paidThrough.plusDays(1);
        if(s.trialEndsOn!=null && !s.trialEndsOn.isBefore(start)) start=s.trialEndsOn.plusDays(1);
        LocalDate end=(Period.valueOf(charge.billingPeriod)==Period.MONTHLY?start.plusMonths(1):start.plusYears(1)).minusDays(1);
        charge.periodStartsOn=start; charge.periodEndsOn=end; charge.status=PaymentStatus.PAID.name(); charge.reviewedAt=clock.instant();
        s.paidThrough=end; s.planId=charge.planId; s.billingPeriod=charge.billingPeriod; s.legacy=false;
    }

    List<GymView> gyms() { return allGyms().stream().map(this::gymView).toList(); }
    GymView gym(String slug) {
        var gym=store.bySlug(slug);
        if(gym==null) throw ApiProblem.missing();
        return gymView(gym);
    }
    @Transactional
    GymView suspend(PlatformPrincipal actor, String slug, boolean suspended) {
        Gym gym=store.lockGymBySlug(slug);
        var sub=subscription(gym.id);
        if (sub.suspended != suspended) {
            sub.suspended=suspended;
            gymAudit(gym, actor, suspended ? "SUSPEND" : "UNSUSPEND", null);
        }
        return gymView(gym);
    }

    @Transactional
    GymView editGym(PlatformPrincipal actor, String slug, GymEdit input) {
        Gym gym=store.lockGymBySlug(slug);
        String name=input.name().strip();
        if (!gym.name.equals(name)) {
            gym.name=name;
            gymAudit(gym, actor, "EDIT", null);
        }
        return gymView(gym);
    }

    @Transactional
    GymView archiveGym(PlatformPrincipal actor, String slug, boolean archive, GymArchive input) {
        Gym gym=store.lockGymBySlug(slug);
        if (gym.archived != archive) {
            gym.archived=archive;
            gymAudit(gym, actor, archive ? "ARCHIVE" : "UNARCHIVE", input.reason().strip());
        }
        return gymView(gym);
    }

    @Transactional
    GymView createGym(PlatformPrincipal actor, GymModels.Register input) {
        Gym gym=store.lockGymBySlug(accounts.createGymByOperator(input).gymSlug());
        gymAudit(gym, actor, "CREATE", null);
        return gymView(gym);
    }

    private void gymAudit(Gym gym, PlatformPrincipal actor, String action, String reason) {
        store.appendPlatformGymAudit(gym.id,actor.username(),action,clock.instant(),reason);
    }
    Dashboard dashboard() {
        var counts=gyms().stream().collect(Collectors.groupingBy(GymView::status,Collectors.counting()));
        var em=store.entityManager();
        long pending=em.createQuery("select count(c) from SaaSCharge c where status='PENDING'",Long.class).getSingleResult();
        var from=LocalDate.now(clock).withDayOfMonth(1).atStartOfDay(clock.getZone()).toInstant();
        BigDecimal revenue=em.createQuery("select sum(c.amount) from SaaSCharge c where status='PAID' and reviewedAt >= :from",BigDecimal.class)
            .setParameter("from",from).getSingleResult();
        return new Dashboard(counts.values().stream().mapToLong(Long::longValue).sum(),counts.getOrDefault(Status.TRIAL,0L),
            counts.getOrDefault(Status.ACTIVE,0L)+counts.getOrDefault(Status.LEGACY,0L),counts.getOrDefault(Status.EXPIRED,0L),
            counts.getOrDefault(Status.SUSPENDED,0L),pending,revenue==null?BigDecimal.ZERO:revenue);
    }
    private List<Gym> allGyms() { return store.entityManager().createQuery("from Gym order by id desc",Gym.class).getResultList(); }
    private SaaSSubscription findSubscription(long id) { return store.entityManager().find(SaaSSubscription.class,id); }
    private SaaSSubscription subscription(long id) {
        var s=findSubscription(id);
        if(s!=null) return s;
        s=new SaaSSubscription(); s.gymId=id; s.legacy=true;
        store.entityManager().persist(s);
        return s;
    }
    private Status status(SaaSSubscription s) {
        if(s==null) return Status.LEGACY;
        LocalDate today=LocalDate.now(clock);
        if(s.suspended) return Status.SUSPENDED;
        if(s.legacy) return Status.LEGACY;
        if(s.paidThrough!=null && !s.paidThrough.isBefore(today)) return Status.ACTIVE;
        if(s.trialEndsOn!=null && !s.trialEndsOn.isBefore(today)) return Status.TRIAL;
        return Status.EXPIRED;
    }
    private static boolean canOperate(Status s) { return s!=Status.SUSPENDED && s!=Status.EXPIRED; }
    private GymView gymView(Gym gym) {
        var s=findSubscription(gym.id);
        Status status=gym.archived ? Status.SUSPENDED : status(s);
        return new GymView(gym.slug,gym.name,status,s==null?null:s.planId,s==null?null:s.trialEndsOn,s==null?null:s.paidThrough,
            s!=null&&s.suspended,canOperate(status),gym.archived);
    }
    private static PlanView planView(SaaSPlan p) {
        return new PlanView(p.id,p.nameAr,p.nameEn,p.descriptionAr,p.descriptionEn,p.monthlyPrice,p.annualPrice,p.active);
    }
    private static PaymentView paymentView(Gym g,SaaSCharge c) {
        return new PaymentView(c.id,g.slug,g.name,c.planId,c.planNameAr,c.planNameEn,Period.valueOf(c.billingPeriod),
            Method.valueOf(c.method),PaymentStatus.valueOf(c.status),c.amount,c.reference,c.createdAt,c.reviewedAt);
    }
}

@Configuration
class PlatformSeed {
    @Bean ApplicationRunner platformPlans(PlatformBilling billing) { return args -> billing.seedPlans(); }
}
