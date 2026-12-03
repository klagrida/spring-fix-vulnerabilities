package com.example.logdemo.logging;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;

import javax.sql.DataSource;

import org.apache.logging.log4j.core.Appender;
import org.apache.logging.log4j.core.Core;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.apache.logging.log4j.core.config.plugins.Plugin;
import org.apache.logging.log4j.core.config.plugins.PluginAttribute;
import org.apache.logging.log4j.core.config.plugins.PluginFactory;

/**
 * Log4j 2 appender that inserts log events <b>that carry an id</b> into the {@code app_log} table.
 * Events without the id are ignored here; the FILE appender still logs them.
 *
 * <p>Declared in log4j2-spring.xml as {@code <DatabaseLog name="DB" idKey="traceId"/>}.
 * Migrated from a Log4j 1 {@code AppenderSkeleton}: see https://github.com/klagrida/log4j-migration/blob/boot4-upgrade/docs/migration-guide.md
 */
@Plugin(name = "DatabaseLog", category = Core.CATEGORY_NAME, elementType = Appender.ELEMENT_TYPE)
public final class DatabaseLogAppender extends AbstractAppender {

    private static final String INSERT_SQL = "insert into app_log"
            + " (logged_at, level, logger, thread, message, trace_id, stack_trace)"
            + " values (?, ?, ?, ?, ?, ?, ?)";

    /** Log4j creates this appender before Spring starts, so Spring sets the DataSource later (see DataSourceConnector). */
    private static volatile DataSource dataSource;

    private final String idKey;

    private DatabaseLogAppender(String name, String idKey) {
        super(name, null, null, true, Property.EMPTY_ARRAY);
        this.idKey = idKey;
    }

    /** Called by Log4j for {@code <DatabaseLog name="DB" idKey="traceId"/>}. */
    @PluginFactory
    public static DatabaseLogAppender createAppender(
            @PluginAttribute("name") String name,
            @PluginAttribute(value = "idKey", defaultString = "traceId") String idKey) {
        return new DatabaseLogAppender(name, idKey);
    }

    public static void setDataSource(DataSource ds) {
        dataSource = ds;
    }

    public String getIdKey() {
        return idKey;
    }

    @Override
    public void append(LogEvent event) {
        String id = event.getContextData().getValue(idKey);
        DataSource ds = dataSource;
        if (id == null || ds == null) {
            return; // no id (or Spring not started yet): not stored in the database
        }
        try (Connection connection = ds.getConnection();
             PreparedStatement ps = connection.prepareStatement(INSERT_SQL)) {
            ps.setTimestamp(1, new Timestamp(event.getTimeMillis()));
            ps.setString(2, event.getLevel().name());
            ps.setString(3, event.getLoggerName());
            ps.setString(4, event.getThreadName());
            ps.setString(5, event.getMessage().getFormattedMessage());
            ps.setString(6, id);
            ps.setString(7, stackTraceOf(event.getThrown()));
            ps.executeUpdate();
        } catch (SQLException e) {
            error("Could not insert log event", event, e);
        }
    }

    private static String stackTraceOf(Throwable thrown) {
        if (thrown == null) {
            return null;
        }
        StringWriter out = new StringWriter();
        thrown.printStackTrace(new PrintWriter(out));
        return out.toString().trim();
    }
}
