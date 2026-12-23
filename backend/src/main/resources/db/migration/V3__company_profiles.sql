CREATE TABLE company_profile (
    code VARCHAR(6) PRIMARY KEY,
    company_name VARCHAR(200) NOT NULL,
    main_business TEXT NOT NULL,
    sector VARCHAR(100) NOT NULL,
    industry VARCHAR(100) NOT NULL,
    segment VARCHAR(100) NOT NULL,
    csrc VARCHAR(200),
    listed DATE,
    founded DATE,
    province VARCHAR(64),
    details TEXT NOT NULL,
    content_hash CHAR(64) NOT NULL,
    updated_at VARCHAR(32) NOT NULL,
    FOREIGN KEY (code) REFERENCES market_stock(code)
);
CREATE INDEX company_industry ON company_profile(segment, code);

CREATE TABLE company_sync (
    run_id CHAR(36) PRIMARY KEY,
    started_at VARCHAR(32) NOT NULL,
    finished_at VARCHAR(32),
    state VARCHAR(16) NOT NULL,
    total_count INT NOT NULL,
    processed_count INT NOT NULL,
    changed_count INT NOT NULL,
    failed_count INT NOT NULL,
    universe_hash CHAR(64) NOT NULL,
    failed_codes TEXT
);
CREATE INDEX company_runs ON company_sync(started_at);
