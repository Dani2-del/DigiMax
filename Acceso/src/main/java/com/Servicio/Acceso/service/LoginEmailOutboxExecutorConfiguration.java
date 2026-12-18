package com.Servicio.Acceso.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
public class LoginEmailOutboxExecutorConfiguration {

    @Bean("loginEmailOutboxExecutor")
    ThreadPoolTaskExecutor loginEmailOutboxExecutor(
            @Value("${app.async.email.core-pool-size:4}") int corePoolSize,
            @Value("${app.async.email.max-pool-size:8}") int maxPoolSize) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(corePoolSize);
        executor.setMaxPoolSize(maxPoolSize);
        // MongoDB remains the backlog; only currently active deliveries live in this executor.
        executor.setQueueCapacity(0);
        executor.setThreadNamePrefix("login-email-outbox-");
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(15);
        return executor;
    }
}
