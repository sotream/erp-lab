-- Lease start and handover mileage, and the return inspection (design D5).
alter table vehicle add column lease_start_date date, add column lease_start_km integer;
-- Leases from before this change: no start date is known, the handover is the mileage now (best guess).
update vehicle set lease_start_km = mileage_km where status = 'LEASED';
alter table vehicle add constraint vehicle_lease_km_check check ((status = 'LEASED') = (lease_start_km is not null));

create table vehicle_return (
    id            uuid          primary key,
    vehicle_id    uuid          not null references vehicle (id),
    contract_id   uuid          not null unique,
    return_date   date          not null,
    start_km      integer       not null,
    odometer_km   integer       not null check (odometer_km >= start_km),
    damages_total numeric(19,2) not null,
    status        varchar(10)   not null check (status in ('RECORDED', 'COMPLETED')),
    recorded_by   varchar(255)  not null,
    recorded_at   timestamptz   not null,
    completed_at  timestamptz
);
create unique index vehicle_return_open_idx on vehicle_return (vehicle_id) where status = 'RECORDED';

create table vehicle_return_damage (
    return_id   uuid          not null references vehicle_return (id),
    position    integer       not null,
    description varchar(200)  not null,
    amount      numeric(19,2) not null check (amount > 0 and amount <= 20000),
    primary key (return_id, position)
);
