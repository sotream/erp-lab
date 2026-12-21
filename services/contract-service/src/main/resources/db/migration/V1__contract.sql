create table contract (
    id                uuid          primary key,
    application_id    uuid          not null,
    customer_id       uuid          not null,
    customer_name     varchar(250)  not null,
    vehicle_id        uuid          not null,
    vin               varchar(17)   not null,
    make              varchar(100)  not null,
    model             varchar(100)  not null,
    list_price        numeric(19,2) not null,
    term_months       integer       not null,
    down_payment      numeric(19,2) not null,
    residual_percent  integer       not null,
    residual_value    numeric(19,2) not null,
    km_per_year       integer       not null,
    annual_rate       numeric(6,4)  not null,
    monthly_payment   numeric(19,2) not null,
    total_payments    numeric(19,2) not null,
    total_interest    numeric(19,2) not null,
    start_date        date          not null,
    status            varchar(10)   not null check (status in ('DRAFT','CANCELLED')),
    cancel_reason     varchar(500),
    cancelled_by      varchar(255),
    cancelled_at      timestamptz,
    created_by        varchar(255)  not null,
    created_at        timestamptz   not null,
    version           bigint        not null
);

-- one live contract per application; a cancelled one frees it
create unique index contract_application_live_idx on contract (application_id) where status <> 'CANCELLED';
create index contract_customer_idx on contract (customer_id);
create index contract_created_idx on contract (created_at desc, id);

create table contract_schedule_row (
    contract_id uuid          not null references contract (id),
    number      integer       not null,
    due_date    date          not null,
    payment     numeric(19,2) not null,
    interest    numeric(19,2) not null,
    principal   numeric(19,2) not null,
    balance     numeric(19,2) not null,
    primary key (contract_id, number)
);
