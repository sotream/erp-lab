create table lease_application (
    id                  uuid          primary key,
    customer_id         uuid          not null references customer (id),
    vehicle_id          uuid          not null,
    vin                 varchar(17)   not null,
    make                varchar(60)   not null,
    model               varchar(60)   not null,
    list_price          numeric(19,2) not null,
    term_months         int           not null check (term_months between 12 and 60),
    down_payment        numeric(12,2) not null check (down_payment >= 0),
    monthly_income      numeric(12,2) not null check (monthly_income > 0),
    monthly_obligations numeric(12,2) not null check (monthly_obligations >= 0),
    payment_estimate    numeric(12,2) not null,
    burden              numeric       not null,
    score               int           not null check (score between 0 and 100),
    status              varchar(10)   not null check (status in ('APPROVED','IN_REVIEW','REJECTED')),
    reasons             text[]        not null,
    decided_by          varchar(255),
    decision_reason     varchar(500),
    decided_at          timestamptz,
    submitted_at        timestamptz   not null,
    version             bigint        not null
);

create index lease_application_status_idx on lease_application (status, submitted_at desc);
create index lease_application_customer_idx on lease_application (customer_id, submitted_at desc);
