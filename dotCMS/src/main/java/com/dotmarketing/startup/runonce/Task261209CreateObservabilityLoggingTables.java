package com.dotmarketing.startup.runonce;

import com.dotmarketing.common.db.DotDatabaseMetaData;
import com.dotmarketing.db.DbConnectionFactory;
import com.dotmarketing.startup.AbstractJDBCStartupTask;
import com.dotmarketing.util.Logger;
import java.sql.SQLException;

/**
 * Creates the stored logging state of the observability portlet: {@code logging_change} (each profile turned on or
 * level set, shared by every node), {@code logging_change_record} (the record of changes), {@code logging_node_state}
 * (the version each node last applied, for confirmations), the {@code logging_change_version_seq} sequence that orders
 * every write, and their indexes. The tables are new and have no foreign keys, so an older release rolled back onto
 * this schema ignores them. Fresh installs get the same objects from {@code postgres.sql}.
 */
public class Task261209CreateObservabilityLoggingTables extends AbstractJDBCStartupTask {

    /**
     * Runs the task only when {@code logging_change} does not exist yet.
     *
     * @return {@code true} when the table is missing
     */
    @Override
    public boolean forceRun() {
        try {
            return !new DotDatabaseMetaData().tableExists(DbConnectionFactory.getConnection(), "logging_change");
        } catch (final SQLException e) {
            Logger.error(this, e.getMessage(), e);
            return false;
        }
    }

    /**
     * Returns the DDL; every statement uses {@code IF NOT EXISTS}, so a second run changes nothing.
     *
     * @return the PostgreSQL script
     */
    @Override
    public String getPostgresScript() {
        return "" // nosemgrep: gitlab.find_sec_bugs.CUSTOM_INJECTION-2 -- fully hardcoded DDL, no user input
                + "CREATE SEQUENCE IF NOT EXISTS logging_change_version_seq;\n"
                + "CREATE TABLE IF NOT EXISTS logging_change (\n"
                + "    id              varchar(36)  NOT NULL PRIMARY KEY,\n"
                + "    kind            varchar(16)  NOT NULL,\n"
                + "    profile_id      varchar(64),\n"
                + "    logger_names    text         NOT NULL,\n"
                + "    level           varchar(10)  NOT NULL,\n"
                + "    status          varchar(20)  NOT NULL,\n"
                + "    origin          varchar(10)  NOT NULL,\n"
                + "    created_by      varchar(100) NOT NULL,\n"
                + "    created_by_name varchar(255),\n"
                + "    created_at      timestamptz  NOT NULL,\n"
                + "    ends_at         timestamptz,\n"
                + "    ended_at        timestamptz,\n"
                + "    ended_by        varchar(100),\n"
                + "    ended_by_name   varchar(255),\n"
                + "    sequence        bigint       NOT NULL,\n"
                + "    version         bigint       NOT NULL,\n"
                + "    modified_at     timestamptz  NOT NULL\n"
                + ");\n"
                + "CREATE INDEX IF NOT EXISTS idx_logging_change_status ON logging_change (status, ends_at);\n"
                + "CREATE UNIQUE INDEX IF NOT EXISTS uq_logging_change_active_profile\n"
                + "    ON logging_change (profile_id) WHERE kind = 'PROFILE' AND status = 'ACTIVE';\n"
                + "CREATE TABLE IF NOT EXISTS logging_change_record (\n"
                + "    id           bigserial    PRIMARY KEY,\n"
                + "    change_id    varchar(36)  NOT NULL,\n"
                + "    action       varchar(20)  NOT NULL,\n"
                + "    kind         varchar(16)  NOT NULL,\n"
                + "    profile_id   varchar(64),\n"
                + "    logger_names text         NOT NULL,\n"
                + "    level        varchar(10),\n"
                + "    actor_id     varchar(100),\n"
                + "    actor_name   varchar(255),\n"
                + "    origin       varchar(10)  NOT NULL,\n"
                + "    occurred_at  timestamptz  NOT NULL,\n"
                + "    ends_at      timestamptz,\n"
                + "    old_ends_at  timestamptz,\n"
                + "    server_id    varchar(36)\n"
                + ");\n"
                + "CREATE INDEX IF NOT EXISTS idx_logging_change_record_time ON logging_change_record (occurred_at DESC);\n"
                + "CREATE TABLE IF NOT EXISTS logging_node_state (\n"
                + "    server_id       varchar(36)  NOT NULL PRIMARY KEY,\n"
                + "    applied_version bigint       NOT NULL,\n"
                + "    applied_at      timestamptz  NOT NULL,\n"
                + "    last_error      varchar(1000)\n"
                + ");";
    }
}
