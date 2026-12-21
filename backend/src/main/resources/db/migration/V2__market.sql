CREATE TABLE market_stock (
    code VARCHAR(6) PRIMARY KEY,
    exchange_code VARCHAR(2) NOT NULL,
    stock_name VARCHAR(64) NOT NULL,
    pinyin VARCHAR(160) NOT NULL,
    initials VARCHAR(64) NOT NULL,
    active BOOLEAN NOT NULL,
    latest_day DATE,
    previous_day DATE,
    synced_at VARCHAR(32),
    sync_error VARCHAR(128)
);
CREATE INDEX market_stock_page ON market_stock(active, code);
CREATE INDEX market_stock_pinyin ON market_stock(pinyin);
CREATE INDEX market_stock_initials ON market_stock(initials);

CREATE TABLE market_daily (
    code VARCHAR(6) NOT NULL,
    trade_day DATE NOT NULL,
    open_price DECIMAL(16,4) NOT NULL,
    high_price DECIMAL(16,4) NOT NULL,
    low_price DECIMAL(16,4) NOT NULL,
    close_price DECIMAL(16,4) NOT NULL,
    volume BIGINT NOT NULL,
    PRIMARY KEY(code,trade_day),
    FOREIGN KEY(code) REFERENCES market_stock(code)
);

CREATE TABLE market_sync (
    run_id VARCHAR(36) PRIMARY KEY,
    started_at VARCHAR(32) NOT NULL,
    finished_at VARCHAR(32),
    state VARCHAR(16) NOT NULL,
    total_count INT NOT NULL,
    processed_count INT NOT NULL,
    failed_count INT NOT NULL,
    written_rows INT NOT NULL,
    latest_day DATE
);
CREATE INDEX market_sync_start ON market_sync(started_at);
