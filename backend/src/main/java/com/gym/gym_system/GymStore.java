package com.gym.gym_system;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Repository;

@Repository
class GymStore {
    private final EntityManager em;
    private final Clock clock;
    GymStore(EntityManager em, Clock clock) { this.em = em; this.clock = clock; }
    EntityManager entityManager() { return em; }

    Gym bySlug(String slug) {
        return em.createQuery("from Gym where slug = :slug", Gym.class)
            .setParameter("slug", slug).getResultStream().findFirst().orElse(null);
    }

    void lockGym(long gym) {
        Gym row = lockGymForBilling(gym);
        if (row.archived) throw new ApiProblem(HttpStatus.FORBIDDEN, "GYM_ARCHIVED", "This workspace is archived.");
        var status = em.find(SaaSSubscription.class, gym);
        if (status == null) return; // Existing v1 workspace: legacy access.
        LocalDate today = LocalDate.now(clock);
        boolean accessible = status.legacy || (status.trialEndsOn != null && !status.trialEndsOn.isBefore(today))
                || (status.paidThrough != null && !status.paidThrough.isBefore(today));
        if (status.suspended || !accessible) {
            throw new ApiProblem(HttpStatus.FORBIDDEN, status.suspended ? "GYM_SUSPENDED" : "SUBSCRIPTION_REQUIRED",
                status.suspended ? "The workspace is suspended; its records are read-only." : "The subscription expired; its records are read-only.");
        }
    }

    Gym lockGymBySlug(String slug) {
        return em.createQuery("from Gym where slug = :slug", Gym.class)
            .setParameter("slug", slug).setLockMode(LockModeType.PESSIMISTIC_WRITE)
            .getResultList().stream().findFirst().orElseThrow(ApiProblem::missing);
    }

    Gym lockGymForBilling(long gym) {
        Gym row = em.find(Gym.class, gym, LockModeType.PESSIMISTIC_WRITE);
        if (row == null) throw ApiProblem.missing();
        return row;
    }

    <T extends GymRecord> T get(Class<T> type, long gym, long id) {
        return em.createQuery("from " + type.getSimpleName() + " where gymId = :gym and id = :id", type)
            .setParameter("gym", gym).setParameter("id", id).getResultStream().findFirst().orElseThrow(ApiProblem::missing);
    }

    <T extends GymRecord> List<T> all(Class<T> type, long gym) {
        return em.createQuery("from " + type.getSimpleName() + " where gymId = :gym order by id desc", type)
            .setParameter("gym", gym).getResultList();
    }

    <T extends GymRecord> T add(T row, long gym) {
        row.gymId = gym;
        em.persist(row);
        return row;
    }

    // Native INSERT does not request generated keys. Audit roles do not need SELECT,
    // UPDATE or DELETE on these tables, and the audit write shares the business transaction.
    void appendMemberAudit(long gym,long member,long staff,String action,Instant at) {
        em.createNativeQuery("""
            insert into gym_member_audit (gym_id,member_id,actor_staff_id,action,occurred_at)
            values (:gym,:member,:staff,:action,:at)
            """).setParameter("gym",gym).setParameter("member",member).setParameter("staff",staff)
            .setParameter("action",action).setParameter("at",at).executeUpdate();
    }

    void appendPlatformGymAudit(long gym,String operator,String action,Instant at,String reason) {
        em.createNativeQuery("""
            insert into platform_gym_audit (gym_id,actor_username,action,changed_at,reason)
            values (:gym,:operator,:action,:at,:reason)
            """).setParameter("gym",gym).setParameter("operator",operator).setParameter("action",action)
            .setParameter("at",at).setParameter("reason",reason).executeUpdate();
    }

    Staff staff(long gym, String username) {
        return em.createQuery("from Staff where gymId = :gym and username = :username", Staff.class)
            .setParameter("gym", gym).setParameter("username", username).getResultStream().findFirst().orElse(null);
    }
}
