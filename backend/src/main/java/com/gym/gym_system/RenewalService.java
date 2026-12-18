package com.gym.gym_system;

import static com.gym.gym_system.RenewalModels.*;

import java.time.*;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly=true)
class RenewalService {
    static final String BEFORE="BEFORE_EXPIRY", EXPIRY="EXPIRY";
    static final ZoneId CAIRO=ZoneId.of("Africa/Cairo");
    private static final int WINDOW_DAYS=14;
    private static final int HISTORY_DAYS=30;
    // Bound output. Counts include all eligible rows; UI can show omitted totals.
    private static final int DASHBOARD_LIMIT=1000, INBOX_LIMIT=100;
    private final GymStore db;
    private final EntityManager em;
    private final Clock clock;
    private final MemberPortal portal;

    RenewalService(GymStore db,EntityManager em,Clock clock,MemberPortal portal) {
        this.db=db;this.em=em;this.clock=clock;this.portal=portal;
    }

    LocalDate today(){ return clock.instant().atZone(CAIRO).toLocalDate(); }
    Settings settings(long gym) {
        var row=em.find(RenewalSettings.class,gym);
        return row==null ? new Settings(true,3,true) : new Settings(row.enabled,row.daysBefore,row.notifyOnExpiry);
    }

    @Transactional
    Settings settings(long gym,Settings in) {
        db.lockGym(gym);
        var row=em.find(RenewalSettings.class,gym);
        boolean create=row==null;
        if(create){ row=new RenewalSettings();row.gymId=gym; }
        row.enabled=in.enabled();row.daysBefore=in.daysBefore();row.notifyOnExpiry=in.notifyOnExpiry();
        if(create)em.persist(row);
        return in;
    }

    Dashboard dashboard(long gym) {
        var now=today();
        var horizon=now.plusDays(WINDOW_DAYS);
        var limit=now.minusDays(HISTORY_DAYS);
        // Only active member records and usable memberships within a bounded history,
        // including valid successors outside the window for renewal detection.
        var expiryCandidates=em.createQuery("""
            select s from Membership s
              where s.gymId=:gym and s.cancelled=false and s.frozenOn is null and s.startDate<=:today
                and s.endDate between :lo and :hi
                and exists(select m.id from Member m where m.gymId=:gym and m.id=s.memberId and m.archived=false)
              order by s.endDate desc,s.id desc
            """,Membership.class).setParameter("gym",gym).setParameter("today",now)
            .setParameter("lo",limit).setParameter("hi",horizon).getResultList();
        if(expiryCandidates.isEmpty())return new Dashboard(now,WINDOW_DAYS,new Counts(0,0,0,0),List.of());
        // One row per member. A subsequent valid subscription makes the candidate RENEWED,
        // rather than an overdue or soon-to-expire work item.
        var candidates=new LinkedHashMap<Long,Membership>();
        expiryCandidates.forEach(s->candidates.putIfAbsent(s.memberId,s));
        var pending=Set.copyOf(em.createQuery("select distinct memberId from MemberPurchaseRequest where gymId=:gym and status='PENDING'",Long.class)
            .setParameter("gym",gym).getResultList());
        var latestEnds=em.createQuery("""
            select s.memberId,max(s.endDate) from Membership s where s.gymId=:gym
              and s.cancelled=false and s.frozenOn is null and s.endDate>=:today group by s.memberId
            """,Object[].class).setParameter("gym",gym).setParameter("today",now).getResultList().stream()
            .collect(Collectors.toMap(v->(Long)v[0],v->(LocalDate)v[1]));
        var members=db.all(Member.class,gym).stream().filter(m->candidates.containsKey(m.id))
            .collect(Collectors.toMap(m->m.id,Function.identity()));
        var prefs=db.all(RenewalPreference.class,gym).stream().filter(p->p.enabled)
            .map(p->p.memberId).collect(Collectors.toSet());
        var contacts=db.all(RenewalFollowUp.class,gym).stream()
            .collect(Collectors.toMap(f->f.membershipId,f->f.updatedAt));
        var rows=new ArrayList<Row>();
        int expiring=0,expired=0,waiting=0,renewed=0;
        for(var s:candidates.values()){
            var next=latestEnds.get(s.memberId);
            String status;
            if(next!=null&&next.isAfter(s.endDate)){status="RENEWED";renewed++;}
            else if(pending.contains(s.memberId)){status="PENDING";waiting++;}
            else if(s.endDate.isBefore(now)){status="EXPIRED";expired++;}
            else {status="EXPIRING";expiring++;}
            var m=members.get(s.memberId);
            if(m!=null)rows.add(new Row(s.id,s.memberId,m.name,m.phone,s.endDate,status,
                contacts.get(s.id),prefs.contains(s.memberId)));
        }
        var priority=Map.of("EXPIRED",0,"EXPIRING",1,"PENDING",2,"RENEWED",3);
        rows.sort(Comparator.comparingInt((Row r)->priority.get(r.status()))
            .thenComparing(Row::endDate).thenComparingLong(Row::membershipId));
        return new Dashboard(now,WINDOW_DAYS,new Counts(expiring,expired,waiting,renewed),
            rows.stream().limit(DASHBOARD_LIMIT).toList());
    }

    @Transactional
    Contact markContacted(long gym,long membership) {
        db.lockGym(gym);
        var sub=db.get(Membership.class,gym,membership);
        var m=db.get(Member.class,gym,sub.memberId);
        if(m.archived||sub.cancelled||sub.frozenOn!=null)
            throw ApiProblem.conflict("RENEWAL_NOT_ACTIONABLE","This membership is not eligible for renewal follow-up.");
        var f=em.createQuery("from RenewalFollowUp where gymId=:gym and membershipId=:membership",RenewalFollowUp.class)
            .setParameter("gym",gym).setParameter("membership",membership).getResultStream().findFirst().orElse(null);
        boolean create=f==null;
        if(create){f=new RenewalFollowUp();f.membershipId=membership;f.memberId=m.id;}
        f.updatedAt=clock.instant();
        if(create)db.add(f,gym);
        return new Contact(f.updatedAt);
    }

    Preference preference(MemberPortalModels.Principal actor) {
        var m=authorizedMember(actor);
        var p=preference(actor.gymId(),m.id);
        return new Preference(p!=null&&p.enabled);
    }

    @Transactional
    Preference preference(MemberPortalModels.Principal actor,Preference input) {
        // Even if a gym is suspended, the member can still revoke consent.
        long gym=actor.gymId();
        db.lockGymForBilling(gym);
        var m=authorizedMember(actor);
        var p=preference(gym,m.id);
        if(p==null){
            if(!input.renewalOptIn())return input;
            p=new RenewalPreference();p.memberId=m.id;p.enabled=true;p.updatedAt=clock.instant();db.add(p,gym);
        }else if(p.enabled!=input.renewalOptIn()){
            p.enabled=input.renewalOptIn();p.updatedAt=clock.instant();
        }
        return input;
    }

    List<Notice> inbox(MemberPortalModels.Principal actor) {
        var m=authorizedMember(actor);
        return em.createQuery("from RenewalNotification where gymId=:gym and memberId=:member order by createdAt desc,id desc",RenewalNotification.class)
            .setParameter("gym",actor.gymId()).setParameter("member",m.id).setMaxResults(INBOX_LIMIT).getResultList().stream()
            .map(n->new Notice(n.id,n.rule,n.expiresOn,n.createdAt,n.readAt)).toList();
    }

    /**
     * Reconcile just this member when they open the inbox. The daily background
     * job is optional: a sleeping host can miss a tick. Never deliver externally
     * and never create a pre-expiry notification once the membership has expired.
     */
    @Transactional
    List<Notice> refreshInbox(MemberPortalModels.Principal actor) {
        long gym=actor.gymId();
        var date=today();
        var m=authorizedMember(actor);
        var initial=preference(gym,m.id);
        if(initial==null||!initial.enabled||!accessible(gym,date))return inbox(actor);
        db.lockGymForBilling(gym);
        m=authorizedMember(actor);
        var current=preference(gym,m.id);
        if(current==null||!current.enabled||!accessible(gym,date))return inbox(actor);
        var cfg=settings(gym);
        if(cfg.enabled()) {
            if(cfg.notifyOnExpiry())create(gym,date,date,date,EXPIRY,m.id);
            create(gym,date,date.plusDays(1),date.plusDays(cfg.daysBefore()),BEFORE,m.id);
        }
        return inbox(actor);
    }

    @Transactional
    Read read(MemberPortalModels.Principal actor,long id) {
        long gym=actor.gymId();
        db.lockGymForBilling(gym);
        var m=authorizedMember(actor);
        var n=em.createQuery("from RenewalNotification where gymId=:gym and memberId=:member and id=:id",RenewalNotification.class)
            .setParameter("gym",gym).setParameter("member",m.id).setParameter("id",id)
            .getResultStream().findFirst().orElseThrow(ApiProblem::missing);
        if(n.readAt==null)n.readAt=clock.instant();
        return new Read(n.readAt);
    }

    private Member authorizedMember(MemberPortalModels.Principal actor) {
        return portal.activeMember(actor);
    }

    private RenewalPreference preference(long gym,long member) {
        return em.createQuery("from RenewalPreference where gymId=:gym and memberId=:member",RenewalPreference.class)
            .setParameter("gym",gym).setParameter("member",member).getResultStream().findFirst().orElse(null);
    }

    List<Long> candidateGyms(LocalDate date,long after,int limit) {
        return em.createQuery("""
            select distinct s.gymId from Membership s
              where s.gymId>:after and s.cancelled=false and s.frozenOn is null
                and s.endDate between :today and :last
              order by s.gymId
            """,Long.class).setParameter("after",after).setParameter("today",date).setParameter("last",date.plusDays(14))
            .setMaxResults(limit).getResultList();
    }

    @Transactional
    int createNotices(long gym,LocalDate date) {
        // All member purchase decisions, consent changes and membership edits take the
        // same tenant lock. This makes checks and inserts atomic with them, using the
        // database uniqueness constraints as an additional deduplication boundary.
        db.lockGymForBilling(gym);
        if(!accessible(gym,date))return 0;
        var cfg=settings(gym);
        if(!cfg.enabled())return 0;
        int created=0;
        if(cfg.notifyOnExpiry())created+=create(gym,date,date,date,EXPIRY,null);
        created+=create(gym,date,date.plusDays(cfg.daysBefore()),date.plusDays(cfg.daysBefore()),BEFORE,null);
        return created;
    }

    private boolean accessible(long gym,LocalDate date) {
        var workspace=em.find(Gym.class,gym);
        if(workspace==null||workspace.archived)return false;
        var s=em.find(SaaSSubscription.class,gym);
        return s==null||(!s.suspended&&(s.legacy
            ||(s.trialEndsOn!=null&&!s.trialEndsOn.isBefore(date))
            ||(s.paidThrough!=null&&!s.paidThrough.isBefore(date))));
    }

    private int create(long gym,LocalDate date,LocalDate first,LocalDate last,String kind,Long member) {
        var query=em.createQuery("""
            select s from Membership s where s.gymId=:gym and s.cancelled=false and s.frozenOn is null
              and s.startDate<=:today and s.endDate between :first and :last
              and exists(select m.id from Member m where m.gymId=:gym and m.id=s.memberId and m.archived=false)
              and exists(select a.id from MemberPortalAccount a where a.gymId=:gym and a.memberId=s.memberId and a.status='ACTIVE')
              and exists(select p.id from RenewalPreference p where p.gymId=:gym and p.memberId=s.memberId and p.enabled=true)
              and not exists(select r.id from MemberPurchaseRequest r where r.gymId=:gym and r.memberId=s.memberId and r.status='PENDING')
              and not exists(select x.id from Membership x where x.gymId=:gym and x.memberId=s.memberId and x.cancelled=false
                  and x.frozenOn is null and x.endDate>s.endDate)
              and not exists(select n.id from RenewalNotification n where n.gymId=:gym and n.membershipId=s.id
                  and n.rule=:kind and (n.scheduledFor=:today or n.expiresOn=s.endDate))
            """+(member==null?"":" and s.memberId=:member"),Membership.class)
            .setParameter("gym",gym).setParameter("today",date).setParameter("first",first).setParameter("last",last)
            .setParameter("kind",kind);
        if(member!=null)query.setParameter("member",member);
        var due=query.getResultList();
        if(due.isEmpty())return 0;
        var boundaryQuery=em.createQuery("""
            select a.memberId,a.phone,m.phone from MemberPortalAccount a, Member m
              where a.gymId=:gym and m.gymId=:gym and a.memberId=m.id and a.status='ACTIVE'
            """+(member==null?"":" and a.memberId=:member"),Object[].class).setParameter("gym",gym);
        if(member!=null)boundaryQuery.setParameter("member",member);
        var linked=boundaryQuery.getResultList().stream()
            .filter(r->r[1].equals(MemberPortal.normalizedOrNull((String)r[2])))
            .map(r->(Long)r[0]).collect(Collectors.toSet());
        int created=0;
        for(var s:due){
            if(!linked.contains(s.memberId))continue;
            var n=new RenewalNotification();n.memberId=s.memberId;n.membershipId=s.id;
            n.rule=kind;n.scheduledFor=date;n.expiresOn=s.endDate;n.createdAt=clock.instant();
            db.add(n,gym);
            created++;
        }
        return created;
    }
}
