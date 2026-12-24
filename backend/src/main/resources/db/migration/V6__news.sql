CREATE TABLE news_item (
 id CHAR(64) PRIMARY KEY,
 url_hash CHAR(64) NOT NULL UNIQUE,
 title VARCHAR(500) NOT NULL,
 summary TEXT NOT NULL,
 source_name VARCHAR(120) NOT NULL,
 source_url VARCHAR(1024) NOT NULL,
 kind VARCHAR(16) NOT NULL,
 published DATETIME NOT NULL
);
CREATE INDEX news_time ON news_item(published,id);
CREATE INDEX news_kind ON news_item(kind,published);
CREATE TABLE news_link (
 item_id CHAR(64) NOT NULL,
 tag VARCHAR(100) NOT NULL,
 PRIMARY KEY(item_id,tag),
 FOREIGN KEY(item_id) REFERENCES news_item(id)
);
CREATE INDEX news_tag ON news_link(tag,item_id);
CREATE TABLE news_sync (
 channel VARCHAR(32) PRIMARY KEY,
 watermark DATETIME,
 state VARCHAR(16) NOT NULL,
 checked_at DATETIME NOT NULL,
 added INT NOT NULL
);
