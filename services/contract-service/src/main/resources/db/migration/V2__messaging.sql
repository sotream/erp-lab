create table outbox (
    seq         bigserial    primary key,
    event_id    uuid         not null unique,
    topic       varchar(100) not null,
    message_key varchar(100) not null,
    payload     text         not null,
    created_at  timestamptz  not null,
    sent_at     timestamptz
);
create index outbox_unsent_idx on outbox (seq) where sent_at is null;

create table processed_event (
    event_id     uuid        primary key,
    processed_at timestamptz not null
);
