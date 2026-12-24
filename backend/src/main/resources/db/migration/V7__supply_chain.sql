CREATE TABLE chain_report (
 issuer VARCHAR(6) NOT NULL,
 fiscal_year INT NOT NULL,
 notice_id VARCHAR(24) NOT NULL,
 published DATE NOT NULL,
 source_url VARCHAR(280) NOT NULL,
 checked_at DATETIME NOT NULL,
 state VARCHAR(24) NOT NULL,
 anonymous_count INT NOT NULL,
 PRIMARY KEY(issuer,fiscal_year)
);
CREATE TABLE chain_edge (
 issuer VARCHAR(6) NOT NULL,
 fiscal_year INT NOT NULL,
 side VARCHAR(12) NOT NULL,
 position_no INT NOT NULL,
 partner VARCHAR(255) NOT NULL,
 partner_code VARCHAR(6),
 share_pct DECIMAL(9,4),
 PRIMARY KEY(issuer,fiscal_year,side,position_no),
 FOREIGN KEY (issuer,fiscal_year) REFERENCES chain_report(issuer,fiscal_year)
);
CREATE INDEX chain_reverse ON chain_edge(partner_code,fiscal_year);
CREATE INDEX chain_partner ON chain_edge(partner);
CREATE TABLE chain_sync (
 run_id VARCHAR(36) PRIMARY KEY,
 started_at DATETIME NOT NULL,
 finished_at DATETIME,
 state VARCHAR(20) NOT NULL,
 processed INT NOT NULL,
 failed INT NOT NULL,
 named_count INT NOT NULL
);
