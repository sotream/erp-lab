create table vehicle (
    id          uuid          primary key,
    vin         char(17)      not null unique,
    make        varchar(60)   not null,
    model       varchar(60)   not null,
    year        smallint      not null,
    list_price  numeric(19,2) not null check (list_price > 0),
    mileage_km  integer       not null check (mileage_km >= 0),
    status      varchar(16)   not null check (status in ('IN_STOCK','LEASED','IN_SERVICE','SOLD')),
    version     bigint        not null,
    created_at  timestamptz   not null
);

create index vehicle_status_created_idx on vehicle (status, created_at desc, id desc);
