-- qr-ivo payment tables for MySQL 8. qr-ivo never runs this file: run it through Flyway, Liquibase or
-- spring.sql.init before setting qr-ivo.payments.store=jdbc.
-- Times are milliseconds since 1970-01-01 UTC, so no database or driver can shift them by a time zone.
-- pending_order_id holds order_id while the request is PENDING, else NULL: its unique index allows only
-- one PENDING request per order, on every database.
-- utf8mb4_bin: IDs and references must match exactly, upper and lower case included, and notes can
-- hold any language. The two long columns are TEXT to stay under MySQL's 65,535-byte row limit.

CREATE TABLE qr_ivo_payment (
    id                       VARCHAR(64)   NOT NULL,
    order_id                 VARCHAR(100)  NOT NULL,
    payee_id                 VARCHAR(64)   NOT NULL,
    amount                   DECIMAL(10,2) NOT NULL,
    currency                 VARCHAR(3)    NOT NULL,
    reference                VARCHAR(35)   NOT NULL,
    note                     VARCHAR(500),
    gateway_qr_id            VARCHAR(100),
    gateway_qr_content       TEXT,
    gateway_qr_image_url     TEXT,
    gateway_qr_closes_at     BIGINT,
    status                   VARCHAR(20)   NOT NULL,
    created_at               BIGINT        NOT NULL,
    expires_at               BIGINT        NOT NULL,
    paid_at                  BIGINT,
    confirmation_source      VARCHAR(20),
    confirmation_external_id VARCHAR(100),
    confirmation_note        VARCHAR(500),
    review_count             INT           NOT NULL,
    notified_at              BIGINT,
    pending_events           VARCHAR(100),
    notify_attempts          INT,
    next_notify_at           BIGINT,
    pending_order_id         VARCHAR(100),
    version                  BIGINT        NOT NULL,
    CONSTRAINT qr_ivo_payment_pk PRIMARY KEY (id),
    CONSTRAINT qr_ivo_payment_reference_uk UNIQUE (reference),
    CONSTRAINT qr_ivo_payment_pending_order_uk UNIQUE (pending_order_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE INDEX qr_ivo_payment_order_idx ON qr_ivo_payment (order_id);
CREATE INDEX qr_ivo_payment_status_expires_idx ON qr_ivo_payment (status, expires_at);
CREATE INDEX qr_ivo_payment_next_notify_idx ON qr_ivo_payment (next_notify_at);

CREATE TABLE qr_ivo_payment_review (
    payment_id               VARCHAR(64)   NOT NULL,
    position                 INT           NOT NULL,
    reason                   VARCHAR(30)   NOT NULL,
    source                   VARCHAR(20)   NOT NULL,
    external_id              VARCHAR(100)  NOT NULL,
    paid_amount              DECIMAL(10,2) NOT NULL,
    recorded_at              BIGINT        NOT NULL,
    CONSTRAINT qr_ivo_payment_review_pk PRIMARY KEY (payment_id, position),
    CONSTRAINT qr_ivo_payment_review_payment_fk FOREIGN KEY (payment_id) REFERENCES qr_ivo_payment (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
