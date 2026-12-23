CREATE TABLE announcement (
 code VARCHAR(6) NOT NULL,
 notice_id VARCHAR(24) NOT NULL,
 title VARCHAR(1000) NOT NULL,
 published DATE NOT NULL,
 category VARCHAR(32) NOT NULL,
 major_event BOOLEAN NOT NULL,
 source_type VARCHAR(500) NOT NULL,
 pdf_path VARCHAR(256),
 PRIMARY KEY(code,notice_id)
);
CREATE INDEX announcement_time ON announcement(published,notice_id,code);
CREATE INDEX announcement_kind ON announcement(category,published);
CREATE INDEX announcement_major ON announcement(major_event,published);
CREATE INDEX announcement_document ON announcement(notice_id);
CREATE TABLE announcement_pdf (
 pdf_path VARCHAR(256) PRIMARY KEY,
 content LONGBLOB NOT NULL
);
CREATE TABLE announcement_sync (
 run_id VARCHAR(36) PRIMARY KEY,
 started_at VARCHAR(40) NOT NULL,
 finished_at VARCHAR(40),
 state VARCHAR(20) NOT NULL,
 processed_count INT NOT NULL,
 through_day DATE
);
