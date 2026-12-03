package dev.finedata.catalog.internal;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration(proxyBeanMethods = false)
class CatalogRuntime {
    @Bean
    ThreadPoolTaskScheduler taskScheduler() { return scheduler("ingestion-"); }

    @Bean
    ThreadPoolTaskScheduler catalogScheduler() { return scheduler("catalog-"); }

    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="finedata.iceberg-enabled", havingValue="true")
    ThreadPoolTaskScheduler icebergScheduler() { return scheduler("iceberg-"); }

    private ThreadPoolTaskScheduler scheduler(String name) {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix(name);
        return scheduler;
    }

    @Bean
    ThreadPoolTaskExecutor sqlExecutor() {
        var pool = new ThreadPoolTaskExecutor();
        pool.setCorePoolSize(2);
        pool.setMaxPoolSize(2);
        pool.setQueueCapacity(0);
        pool.setThreadNamePrefix("explorer-");
        return pool;
    }
}
