package com.gym.gym_system;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** Cairo daytime in-app scheduler. No provider, phone delivery, or external I/O. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name="gym.renewals.scheduler",havingValue="true",matchIfMissing=true)
class RenewalJob {
    private static final Logger log=LoggerFactory.getLogger(RenewalJob.class);
    private static final int BATCH=100, MAX_BATCHES_PER_TICK=5;
    private final RenewalService service;
    private final Clock clock;
    private LocalDate cursorDay;
    private long cursor;

    RenewalJob(RenewalService service,Clock clock){this.service=service;this.clock=clock;}

    @Scheduled(fixedDelayString="${gym.renewals.tick-ms:900000}",initialDelayString="${gym.renewals.initial-delay-ms:60000}")
    public synchronized void tick(){
        var local=clock.instant().atZone(RenewalService.CAIRO);
        if(local.toLocalTime().isBefore(LocalTime.of(9,0)))return;
        var today=local.toLocalDate();
        if(!today.equals(cursorDay)){cursorDay=today;cursor=0;}
        for(int i=0;i<MAX_BATCHES_PER_TICK;i++){
            var gyms=service.candidateGyms(today,cursor,BATCH);
            for(long gym:gyms){
                try{service.createNotices(gym,today);}
                catch(RuntimeException e){log.warn("renewal_notice_batch_failed type={}",e.getClass().getSimpleName());}
                cursor=gym;
            }
            if(gyms.size()<BATCH){cursor=0;return;}
        }
    }
}
