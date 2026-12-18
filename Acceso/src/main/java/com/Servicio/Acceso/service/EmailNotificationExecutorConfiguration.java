package com.Servicio.Acceso.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
public class EmailNotificationExecutorConfiguration {

    @Bean("emailNotificationExecutor")
    ThreadPoolTaskExecutor emailNotificationExecutor(
            @Value("${app.async.email.core-pool-size:4}") int corePoolSize,
            @Value("${app.async.email.max-pool-size:8}") int maxPoolSize,
            @Value("${app.async.email.queue-capacity:100}") int queueCapacity) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(corePoolSize);
        executor.setMaxPoolSize(maxPoolSize);
        executor.setQueueCapacity(queueCapacity);
        executor.setThreadNamePrefix("email-notification-");
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(10);
        return executor;
    }
}
