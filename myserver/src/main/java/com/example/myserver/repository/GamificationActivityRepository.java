package com.example.myserver.repository;

import jakarta.persistence.EntityManager;
import java.sql.Date;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.Set;
import org.springframework.stereotype.Repository;

/** Date-only, member-indexed queries; health record entities and full reward history are never loaded. */
@Repository
public class GamificationActivityRepository {
    private final EntityManager em;
    public GamificationActivityRepository(EntityManager em) { this.em = em; }

    /** One bounded existence query, before the insert and while the member mutation lock is held. */
    public CreationHistory creationHistory(Long memberId, LocalDate recordDate) {
        Object[] result = (Object[]) em.createNativeQuery("""
                select
                  case when exists (select 1 from food_records where member_id=:member and record_date=:day)
                    or exists (select 1 from exercise_records where member_id=:member and record_date=:day)
                    or exists (select 1 from weight_records where member_id=:member and record_date=:day)
                    or exists (select 1 from reward_events where member_id=:member and reward_date=:day
                      and reward_type in ('FOOD_RECORDED','EXERCISE_RECORDED','WEIGHT_RECORDED'))
                    then 1 else 0 end,
                  case when exists (select 1 from food_records where member_id=:member)
                    or exists (select 1 from exercise_records where member_id=:member)
                    or exists (select 1 from weight_records where member_id=:member)
                    or exists (select 1 from reward_events where member_id=:member
                      and reward_type in ('FOOD_RECORDED','EXERCISE_RECORDED','WEIGHT_RECORDED'))
                    then 1 else 0 end
                """).setParameter("member", memberId).setParameter("day", recordDate).getSingleResult();
        return new CreationHistory(((Number) result[0]).intValue() != 0, ((Number) result[1]).intValue() != 0);
    }

    public record CreationHistory(boolean hadDayRecordOrReward, boolean hadAnyRecordOrReward) {}

    public LocalDate latestActiveDate(Long memberId, LocalDate today) {
        Object result = em.createNativeQuery("""
                select max(active_date) from (
                  select max(record_date) active_date from food_records where member_id=:member and record_date<=:today
                  union all select max(record_date) from exercise_records where member_id=:member and record_date<=:today
                  union all select max(record_date) from weight_records where member_id=:member and record_date<=:today
                ) active_dates
                """).setParameter("member", memberId).setParameter("today", today).getSingleResult();
        return result == null ? null : date(result);
    }

    public Set<LocalDate> activeDates(Long memberId, LocalDate start, LocalDate end) {
        return dates(em.createNativeQuery("""
                select record_date from food_records where member_id=:member and record_date between :start and :end
                union select record_date from exercise_records where member_id=:member and record_date between :start and :end
                union select record_date from weight_records where member_id=:member and record_date between :start and :end
                """).setParameter("member", memberId).setParameter("start", start).setParameter("end", end).getResultList());
    }

    public Set<LocalDate> eligibleDates(Long memberId, LocalDate start, LocalDate end) {
        return dates(em.createNativeQuery("""
                select distinct r.reward_date from reward_events r
                where r.member_id=:member and r.reward_date between :start and :end
                  and r.reward_type in ('FOOD_RECORDED','EXERCISE_RECORDED','WEIGHT_RECORDED')
                  and (exists (select 1 from food_records f where f.member_id=r.member_id and f.record_date=r.reward_date)
                    or exists (select 1 from exercise_records e where e.member_id=r.member_id and e.record_date=r.reward_date)
                    or exists (select 1 from weight_records w where w.member_id=r.member_id and w.record_date=r.reward_date))
                """).setParameter("member", memberId).setParameter("start", start).setParameter("end", end).getResultList());
    }

    private static Set<LocalDate> dates(java.util.List<?> values) {
        Set<LocalDate> result = new HashSet<>();
        values.forEach(value -> result.add(date(value)));
        return result;
    }
    private static LocalDate date(Object value) {
        if (value instanceof LocalDate localDate) return localDate;
        return ((Date) value).toLocalDate();
    }
}
