CREATE TABLE app_resource (id VARCHAR(36) NOT NULL, kind VARCHAR(32) NOT NULL, archived BOOLEAN NOT NULL DEFAULT FALSE, payload LONGTEXT NOT NULL, updated_at VARCHAR(40) NOT NULL, PRIMARY KEY(id,kind));
CREATE INDEX idx_resource_kind ON app_resource(kind);
CREATE TABLE request_key (scope VARCHAR(100) NOT NULL, request_key VARCHAR(64) NOT NULL, digest VARCHAR(64) NOT NULL, resource_id VARCHAR(36) NOT NULL, state VARCHAR(24) NOT NULL, response_json LONGTEXT, PRIMARY KEY(scope, request_key));
CREATE TABLE analysis_event (analysis_id VARCHAR(36) NOT NULL, event_id BIGINT NOT NULL, payload LONGTEXT NOT NULL, PRIMARY KEY(analysis_id,event_id));
