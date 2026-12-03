package com.example.logdemo.logging;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.logdemo.support.PostgresIntegrationTest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Map;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.Reconfigurable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Logs through the SLF4J API, exactly like application code, and checks what lands in PostgreSQL. */
class DatabaseLogAppenderIntegrationTest extends PostgresIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger("com.example.logdemo.it.AppenderProbe");

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void cleanTable() {
        jdbc.execute("truncate table app_log restart identity");
    }

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void storesEventsThatHaveATraceId() {
        MDC.put("traceId", "trace-1");

        log.debug("debug with id");
        log.info("info with id");
        log.warn("warn with id");

        assertThat(jdbc.queryForList("select message from app_log order by id", String.class))
                .containsExactly("debug with id", "info with id", "warn with id");
    }

    @Test
    void ignoresEventsWithoutTraceIdButTheFileStillHasThem() throws IOException {
        String message = "no id " + UUID.randomUUID();

        log.warn(message);

        assertThat(jdbc.queryForObject("select count(*) from app_log", Integer.class)).isZero();
        assertThat(new String(Files.readAllBytes(Paths.get("logs/app.log")), StandardCharsets.UTF_8))
                .contains(message);
    }

    /**
     * Log4j 2 builds new appender instances when it reloads its configuration (what monitorInterval does).
     * The DataSource is static, so the new instance keeps inserting.
     */
    @Test
    void keepsWritingAfterLog4jReconfiguration() {
        LoggerContext context = (LoggerContext) LogManager.getContext(false);
        Object before = context.getConfiguration().getAppenders().get("DB");

        Configuration reloaded = ((Reconfigurable) context.getConfiguration()).reconfigure();
        context.setConfiguration(reloaded);

        assertThat(context.getConfiguration().getAppenders().get("DB")).isNotSameAs(before);
        MDC.put("traceId", "trace-reload");
        log.info("written by the new appender instance");
        assertThat(jdbc.queryForList("select message from app_log", String.class))
                .containsExactly("written by the new appender instance");
    }

    @Test
    void storesAllEventFields() {
        MDC.put("traceId", "trace-123");

        log.error("Payment {} failed", 42, new IllegalStateException("card declined"));

        Map<String, Object> row = jdbc.queryForMap("select * from app_log");
        assertThat(row.get("level")).isEqualTo("ERROR");
        assertThat(row.get("logger")).isEqualTo("com.example.logdemo.it.AppenderProbe");
        assertThat(row.get("thread")).isEqualTo(Thread.currentThread().getName());
        assertThat(row.get("message")).isEqualTo("Payment 42 failed");
        assertThat(row.get("trace_id")).isEqualTo("trace-123");
        assertThat((String) row.get("stack_trace"))
                .startsWith("java.lang.IllegalStateException: card declined")
                .contains("at " + getClass().getName());
        assertThat(row.get("logged_at")).isNotNull();
    }
}
