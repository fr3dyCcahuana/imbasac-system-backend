package com.paulfernandosr.possystembackend.timeactivity.infrastructure;

import com.paulfernandosr.possystembackend.timeactivity.application.TimeActivityService;
import com.paulfernandosr.possystembackend.timeactivity.application.ActivityManagementService;
import com.paulfernandosr.possystembackend.timeactivity.domain.ActivityManagement.Policy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "imbasac.time-activity", name = "enabled", havingValue = "true")
public class TimeActivityConfiguration {
    @Bean
    TimeActivityService timeActivityService(JdbcClient jdbc,
            @Value("${imbasac.time-activity.idle-minutes:10}") int idleMinutes,
            @Value("${imbasac.time-activity.policy-version:1}") int policyVersion,
            @Value("${imbasac.time-activity.read-commercial-results:false}") boolean readCommercialResults) {
        var service=new TimeActivityService(new TimeActivityStore(jdbc), idleMinutes, policyVersion, readCommercialResults);
        var store=new ActivityManagementStore(jdbc);
        service.usePolicy(()->store.policy(new Policy(idleMinutes,policyVersion,90,false)));
        return service;
    }
    @Bean
    ActivityManagementService activityManagementService(TimeActivityService activity,JdbcClient jdbc,
            @Value("${imbasac.time-activity.idle-minutes:10}") int idle,
            @Value("${imbasac.time-activity.policy-version:1}") int version) {
        return new ActivityManagementService(activity,new TimeActivityStore(jdbc),new ActivityManagementStore(jdbc),new Policy(idle,version,90,false));
    }
}
