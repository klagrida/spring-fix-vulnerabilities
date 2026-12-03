package com.example.logdemo;

import com.example.logdemo.customer.CustomerService;
import com.example.logdemo.customer.DuplicateCustomerException;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Registers a few customers on startup (including one duplicate) so that running the JAR
 * produces INFO logs on the console/file and a WARN row in the app_log table.
 */
@Slf4j
@RequiredArgsConstructor
@Component
@ConditionalOnProperty(name = "logdemo.runner.enabled", havingValue = "true", matchIfMissing = true)
public class DemoRunner implements CommandLineRunner {

    private final CustomerService customerService;

    @Override
    public void run(String... args) {
        String traceId = UUID.randomUUID().toString();
        MDC.put("traceId", traceId);
        try {
            log.info("Demo run started");
            String email = "jane.doe+" + traceId.substring(0, 8) + "@example.com";
            customerService.register("Jane Doe", email);
            try {
                customerService.register("Jane Doe", email);
            } catch (DuplicateCustomerException expected) {
                log.info("Duplicate registration was rejected as expected");
            }
            log.info("Demo run finished");
        } finally {
            MDC.remove("traceId");
        }
    }
}
