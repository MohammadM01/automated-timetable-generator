-- =============================================================================
-- iSM Timetables — V3 Spring Session JDBC Tables (PostgreSQL)
-- =============================================================================
-- Reference: org/springframework/session/jdbc/schema-postgresql.sql
--            from spring-session-jdbc:4.2.0 (managed by Spring Boot 4.2.1).
-- Placed explicitly inside the dedicated application schema (${appSchema}).
-- Automatic schema initialization is disabled (initialize-schema: never).
-- =============================================================================

CREATE TABLE "${appSchema}".spring_session (
  primary_id char(36) NOT NULL,
  session_id char(36) NOT NULL,
  creation_time bigint NOT NULL,
  last_access_time bigint NOT NULL,
  max_inactive_interval integer NOT NULL,
  expiry_time bigint NOT NULL,
  principal_name varchar(100),
  CONSTRAINT pk_spring_session PRIMARY KEY (primary_id)
);

CREATE UNIQUE INDEX ix_spring_session_session_id
  ON "${appSchema}".spring_session (session_id);

CREATE INDEX ix_spring_session_expiry_time
  ON "${appSchema}".spring_session (expiry_time);

CREATE INDEX ix_spring_session_principal_name
  ON "${appSchema}".spring_session (principal_name);

CREATE TABLE "${appSchema}".spring_session_attributes (
  session_primary_id char(36) NOT NULL,
  attribute_name varchar(200) NOT NULL,
  attribute_bytes bytea NOT NULL,
  CONSTRAINT pk_spring_session_attributes PRIMARY KEY (session_primary_id, attribute_name),
  CONSTRAINT fk_spring_session_attributes_session
    FOREIGN KEY (session_primary_id)
    REFERENCES "${appSchema}".spring_session (primary_id)
    ON DELETE CASCADE
);

-- Runtime requires full DML solely for session creation, access refresh,
-- revocation, and expired-session cleanup.
REVOKE ALL ON TABLE "${appSchema}".spring_session FROM PUBLIC, "${appRuntimeRole}";
REVOKE ALL ON TABLE "${appSchema}".spring_session_attributes FROM PUBLIC, "${appRuntimeRole}";

GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE "${appSchema}".spring_session TO "${appRuntimeRole}";
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE "${appSchema}".spring_session_attributes TO "${appRuntimeRole}";
