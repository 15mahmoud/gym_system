package com.gym.gym_system;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.*;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:renewal-flow;DB_CLOSE_DELAY=-1",
    "spring.jpa.hibernate.ddl-auto=create-drop","gym.renewals.scheduler=false","gym.demo=false"})
@AutoConfigureMockMvc
class RenewalIntegrationTest {
    @TestConfiguration
    static class Time {
        @Bean @Primary Clock fixedRenewalClock(){
            return Clock.fixed(Instant.parse("2026-05-20T12:00:00Z"), ZoneOffset.UTC);
        }
    }
    private static final LocalDate NOW=LocalDate.of(2026,5,20);
    private final AtomicLong seq=new AtomicLong(1000);
    @Autowired RenewalService renewals;
    @Autowired EntityManager em;
    @Autowired GymStore db;
    @Autowired TransactionTemplate tx;
    @Autowired MockMvc mvc;

    record Fixture(long gym,long member,long plan,long membership,MemberPortalModels.Principal principal) {}

    @Test void optInIsExplicitDedupSurvivesRechecksAndInboxIsMemberPrivate() throws Exception {
        var a=fixture("reminder-main",null,NOW.plusDays(3));
        var sameGymOther=fixture("other-member",a.gym,NOW.plusDays(3));
        var other=fixture("renewal-private",null,NOW.plusDays(3));
        assertThat(renewals.preference(a.principal).renewalOptIn()).isFalse();
        assertThat(renewals.createNotices(a.gym,NOW)).isZero();
        assertThat(renewals.preference(a.principal,new RenewalModels.Preference(true)).renewalOptIn()).isTrue();
        assertThat(renewals.candidateGyms(NOW,0,100)).contains(a.gym,other.gym);
        var job=new RenewalJob(renewals,Clock.fixed(Instant.parse("2026-05-20T12:00:00Z"),ZoneOffset.UTC));
        job.tick(); // automatic Cairo daytime tick
        job.tick(); // periodic recheck cannot send it again
        assertThat(renewals.createNotices(a.gym,NOW)).isZero();
        var notice=renewals.inbox(a.principal).getFirst();
        assertThat(notice.kind()).isEqualTo("BEFORE_EXPIRY");
        assertThat(notice.endDate()).isEqualTo(NOW.plusDays(3));
        assertThat(notice.readAt()).isNull();
        assertThat(renewals.inbox(sameGymOther.principal)).isEmpty();
        assertThat(renewals.inbox(other.principal)).isEmpty();
        assertThatThrownBy(()->renewals.read(sameGymOther.principal,notice.id())).isInstanceOf(ApiProblem.class);
        assertThatThrownBy(()->renewals.read(other.principal,notice.id())).isInstanceOf(ApiProblem.class);
        assertThat(renewals.read(a.principal,notice.id()).readAt()).isNotNull();
        assertThat(renewals.read(a.principal,notice.id()).readAt()).isEqualTo(renewals.inbox(a.principal).getFirst().readAt());
        assertThat(renewals.preference(a.principal,new RenewalModels.Preference(false)).renewalOptIn()).isFalse();
        assertThat(renewals.createNotices(a.gym,NOW.plusDays(3))).isZero();
        assertThat(renewals.inbox(a.principal)).hasSize(1);
        assertThat(mvc.perform(get("/api/member/notifications")).andReturn().getResponse().getStatus()).isEqualTo(401);
        assertThat(mvc.perform(get("/api/renewals")).andReturn().getResponse().getStatus()).isEqualTo(401);
    }

    @Test void pendingRenewedArchivedFrozenSuspendedAndDisabledDoNotReceiveNotices() {
        var pending=fixture("renewal-suppressed",null,NOW.plusDays(3));
        var renewed=fixture("renewed",pending.gym,NOW.plusDays(3));
        var archived=fixture("archived",pending.gym,NOW.plusDays(3));
        var frozen=fixture("frozen",pending.gym,NOW.plusDays(3));
        for(var f:new Fixture[]{pending,renewed,archived,frozen})
            renewals.preference(f.principal,new RenewalModels.Preference(true));
        tx.executeWithoutResult(s->{
            var request=new MemberPurchaseRequest();
            request.memberId=pending.member;request.planId=pending.plan;request.planName="Monthly";
            request.amount=BigDecimal.TEN;request.durationDays=30;request.method="CASH";
            request.status="PENDING";request.createdAt=Instant.parse("2026-05-20T09:00:00Z");db.add(request,pending.gym);
            membership(renewed.gym,renewed.member,renewed.plan,NOW.plusDays(4),NOW.plusDays(33));
            db.get(Member.class,archived.gym,archived.member).archived=true;
            db.get(Membership.class,frozen.gym,frozen.membership).frozenOn=NOW;
        });
        assertThat(renewals.createNotices(pending.gym,NOW)).isZero();
        var d=renewals.dashboard(pending.gym);
        assertThat(d.items()).extracting(RenewalModels.Row::status).containsExactly("PENDING","RENEWED");
        assertThat(d.counts()).isEqualTo(new RenewalModels.Counts(0,0,1,1));
        assertThat(d.items().getFirst().lastContactAt()).isNull();
        assertThat(renewals.markContacted(pending.gym,pending.membership).lastContactAt()).isNotNull();
        assertThat(renewals.dashboard(pending.gym).items().getFirst().lastContactAt()).isNotNull();
        var suspended=fixture("renewal-billing-suspended",null,NOW.plusDays(3));
        renewals.preference(suspended.principal,new RenewalModels.Preference(true));
        tx.executeWithoutResult(s->{
            var p=new SaaSSubscription();p.gymId=suspended.gym;p.legacy=true;p.suspended=true;em.persist(p);
        });
        assertThat(renewals.createNotices(suspended.gym,NOW)).isZero();
        assertThatThrownBy(()->renewals.markContacted(suspended.gym,pending.membership)).isInstanceOf(ApiProblem.class);
        assertThat(renewals.preference(suspended.principal,new RenewalModels.Preference(false)).renewalOptIn()).isFalse();
        var disabled=fixture("renewal-disabled",null,NOW);
        renewals.preference(disabled.principal,new RenewalModels.Preference(true));
        renewals.settings(disabled.gym,new RenewalModels.Settings(false,3,true));
        assertThat(renewals.createNotices(disabled.gym,NOW)).isZero();
        assertThatThrownBy(()->renewals.markContacted(disabled.gym,pending.membership)).isInstanceOf(ApiProblem.class);
    }

    @Test void sleepingHostCatchesUpOnlyForCurrentMembersWhoOptIn() {
        var a=fixture("reminder-catch-up",null,NOW.plusDays(2));
        var sameGymOther=fixture("catchup-other",a.gym,NOW.plusDays(2));
        var expired=fixture("catchup-expired",a.gym,NOW.minusDays(1));
        for(var f:new Fixture[]{a,sameGymOther,expired})
            renewals.preference(f.principal,new RenewalModels.Preference(true));
        assertThat(renewals.inbox(a.principal)).isEmpty();
        assertThat(renewals.refreshInbox(a.principal)).extracting(RenewalModels.Notice::kind)
            .containsExactly("BEFORE_EXPIRY");
        assertThat(renewals.refreshInbox(a.principal)).hasSize(1);
        assertThat(renewals.inbox(sameGymOther.principal)).isEmpty();
        assertThat(renewals.refreshInbox(expired.principal)).isEmpty();
    }

    @Test void staffPhoneChangeInvalidatesPreviousPortalConsentAccess() {
        var a=fixture("renewal-phone-change",null,NOW.plusDays(3));
        renewals.preference(a.principal,new RenewalModels.Preference(true));
        tx.executeWithoutResult(s->{
            var m=db.get(Member.class,a.gym,a.member);
            m.phone="01099999999";m.phoneKey=m.phone;
        });
        assertThat(renewals.createNotices(a.gym,NOW)).isZero();
        assertThatThrownBy(()->renewals.preference(a.principal)).isInstanceOf(ApiProblem.class);
        assertThatThrownBy(()->renewals.inbox(a.principal)).isInstanceOf(ApiProblem.class);
    }

    @Test void changingCadenceDoesNotDuplicateSameRuleAndSecondNoticeIsOptional() {
        var a=fixture("renewal-cadence",null,NOW.plusDays(4));
        renewals.settings(a.gym,new RenewalModels.Settings(true,4,true));
        renewals.preference(a.principal,new RenewalModels.Preference(true));
        assertThat(renewals.createNotices(a.gym,NOW)).isOne();
        renewals.settings(a.gym,new RenewalModels.Settings(true,3,true));
        assertThat(renewals.createNotices(a.gym,NOW.plusDays(1))).isZero();
        assertThat(renewals.createNotices(a.gym,NOW.plusDays(4))).isOne();
        assertThat(renewals.createNotices(a.gym,NOW.plusDays(4))).isZero();
        assertThat(renewals.inbox(a.principal)).extracting(RenewalModels.Notice::kind)
            .containsExactlyInAnyOrder("BEFORE_EXPIRY","EXPIRY");
        var b=fixture("renewal-expiry-off",null,NOW);
        renewals.settings(b.gym,new RenewalModels.Settings(true,3,false));
        renewals.preference(b.principal,new RenewalModels.Preference(true));
        assertThat(renewals.createNotices(b.gym,NOW)).isZero();
    }

    private Fixture fixture(String slug,Long gym,LocalDate ends){
        return tx.execute(s->{
            long g;
            if(gym==null){var row=new Gym();row.slug=slug;row.name=slug;em.persist(row);g=row.id;}
            else g=gym;
            var m=new Member();m.name=slug;m.phone=String.format(java.util.Locale.ROOT,"010%08d",seq.getAndIncrement());m.phoneKey=m.phone;db.add(m,g);
            var p=new Plan();p.name="Monthly";p.durationDays=30;p.price=BigDecimal.TEN;db.add(p,g);
            var z=membership(g,m.id,p.id,NOW.minusDays(10),ends);
            var account=new MemberPortalAccount();account.memberId=m.id;account.phone=MemberPortal.normalize(m.phone);account.submittedName=slug;
            account.status="ACTIVE";account.createdAt=Instant.parse("2026-05-20T09:00:00Z");db.add(account,g);
            return new Fixture(g,m.id,p.id,z.id,new MemberPortalModels.Principal(g,account.id));
        });
    }

    private Membership membership(long gym,long member,long plan,LocalDate start,LocalDate end){
        var m=new Membership();m.memberId=member;m.planId=plan;m.startDate=start;m.endDate=end;m.price=BigDecimal.TEN;
        return db.add(m,gym);
    }
}
