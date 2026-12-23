CREATE TABLE financial_report (
    code VARCHAR(6) NOT NULL,
    report_date DATE NOT NULL,
    org_type VARCHAR(40) NOT NULL,
    currency VARCHAR(12) NOT NULL,
    notice_date DATE,
    revised_date DATE,
    balance_sheet MEDIUMTEXT NOT NULL,
    income_statement MEDIUMTEXT NOT NULL,
    cash_flow MEDIUMTEXT NOT NULL,
    metrics TEXT NOT NULL,
    content_hash CHAR(64) NOT NULL,
    synced_at VARCHAR(32) NOT NULL,
    PRIMARY KEY (code,report_date),
    FOREIGN KEY (code) REFERENCES market_stock(code)
);
CREATE INDEX finance_by_date ON financial_report(report_date,code);

CREATE TABLE finance_sync (
    run_id CHAR(36) PRIMARY KEY,
    started_at VARCHAR(32) NOT NULL,
    finished_at VARCHAR(32),
    state VARCHAR(16) NOT NULL,
    total_count INT NOT NULL,
    processed_count INT NOT NULL,
    changed_count INT NOT NULL,
    failed_count INT NOT NULL,
    failed_codes TEXT,
    last_full DATE
);
CREATE INDEX finance_runs ON finance_sync(started_at);
