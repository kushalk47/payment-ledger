package com.kushalk.ledger.config;

import com.kushalk.ledger.service.OptimisticRetry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling
public class AppConfig {

    @Bean
    OptimisticRetry optimisticRetry(@Value("${ledger.transfer.max-attempts}") int maxAttempts) {
        return OptimisticRetry.withBackoff(maxAttempts);
    }
}
