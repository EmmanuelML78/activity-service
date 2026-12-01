package io.github.emmanuelml78.activityservice.activity.infrastructure.config;

import io.github.emmanuelml78.activityservice.activity.application.port.in.ActivityQueries;
import io.github.emmanuelml78.activityservice.activity.application.port.in.RecordActivityUseCase;
import io.github.emmanuelml78.activityservice.activity.application.port.out.ActivityFeed;
import io.github.emmanuelml78.activityservice.activity.application.port.out.ActivityRepository;
import io.github.emmanuelml78.activityservice.activity.application.service.ActivityQueryService;
import io.github.emmanuelml78.activityservice.activity.application.service.RecordActivityService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Composition root of the activity feature: plain use cases wired to their adapters. */
@Configuration(proxyBeanMethods = false)
class ActivityConfiguration {

    @Bean
    RecordActivityUseCase recordActivityUseCase(ActivityRepository repository, ActivityFeed feed) {
        return new RecordActivityService(repository, feed);
    }

    @Bean
    ActivityQueries activityQueries(ActivityRepository repository, ActivityFeed feed) {
        return new ActivityQueryService(repository, feed);
    }
}
