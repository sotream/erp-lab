create table customer (
    id                  uuid         primary key,
    kind                varchar(7)   not null check (kind in ('PERSON','COMPANY')),
    first_name          varchar(100),
    last_name           varchar(100),
    date_of_birth       date,
    company_name        varchar(100),
    registration_number varchar(50),
    registration_key    varchar(50),
    email               varchar(254) not null,
    email_key           varchar(320) not null,
    sort_name           varchar(250) not null,
    registered_at       timestamptz  not null,
    version             bigint       not null,
    constraint customer_kind_fields check (
        (kind = 'PERSON' and first_name is not null and last_name is not null and date_of_birth is not null
            and company_name is null and registration_number is null and registration_key is null)
        or
        (kind = 'COMPANY' and company_name is not null and registration_number is not null
            and registration_key is not null
            and first_name is null and last_name is null and date_of_birth is null))
);

create unique index customer_email_key_idx on customer (email_key);
create unique index customer_registration_key_idx on customer (registration_key);
create index customer_sort_idx on customer (sort_name, id);
