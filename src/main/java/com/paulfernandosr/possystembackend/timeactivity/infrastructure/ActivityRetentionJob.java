package com.paulfernandosr.possystembackend.timeactivity.infrastructure;

import com.paulfernandosr.possystembackend.timeactivity.domain.ActivityManagement.Policy;
import jakarta.annotation.PreDestroy;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** Own low-priority executor: cleanup does not occupy the stock/SUNAT scheduler. */
@Component
@ConditionalOnProperty(prefix="imbasac.time-activity",name="enabled",havingValue="true")
public class ActivityRetentionJob {
    private final ScheduledExecutorService executor;
    private final AtomicLong deleted=new AtomicLong(),failed=new AtomicLong(),lastRun=new AtomicLong();
    public ActivityRetentionJob(JdbcClient jdbc,PlatformTransactionManager manager) {
        var store=new ActivityManagementStore(jdbc);
        var tx=new TransactionTemplate(manager);tx.setTimeout(3);
        executor=Executors.newSingleThreadScheduledExecutor(r->{Thread thread=new Thread(r,"imbasac-activity-retention");thread.setDaemon(true);thread.setPriority(Thread.MIN_PRIORITY);return thread;});
        executor.scheduleWithFixedDelay(()->{
            try { tx.executeWithoutResult(status->deleted.addAndGet(store.purge(store.policy(new Policy(10,1,90,false)).retentionDays())));lastRun.set(System.currentTimeMillis()); }
            catch(RuntimeException ignored) { failed.incrementAndGet(); }
        },60,3600,TimeUnit.SECONDS);
    }
    public Map<String,Long> health() { return Map.of("deleted",deleted.get(),"failed",failed.get(),"lastRun",lastRun.get()); }
    @PreDestroy public void close() { executor.shutdownNow(); }
}
