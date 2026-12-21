-- Carried km across vehicle swaps and the swap record (design D4). Explicit "is not null" branches: a CHECK passes on NULL.
alter table vehicle add column lease_prior_km integer;
update vehicle set lease_prior_km = 0 where status = 'LEASED';
alter table vehicle add constraint vehicle_lease_prior_km_check
    check ((status = 'LEASED' and lease_prior_km is not null and lease_prior_km >= 0)
        or (status <> 'LEASED' and lease_prior_km is null));
alter table vehicle_return add column prior_km integer not null default 0
    constraint vehicle_return_prior_km_check check (prior_km is not null and prior_km >= 0);

create table vehicle_swap (
    id                 uuid          primary key,
    contract_id        uuid          not null,
    old_vehicle_id     uuid          not null references vehicle (id),
    new_vehicle_id     uuid          not null references vehicle (id),
    swap_date          date          not null,
    start_km           integer       not null,
    odometer_km        integer       not null,
    prior_km           integer       not null,
    new_start_km       integer       not null,
    damages_total      numeric(19,2) not null,
    old_vehicle_status varchar(16)   not null,
    recorded_by        varchar(255)  not null,
    recorded_at        timestamptz   not null,
    constraint vehicle_swap_km_check check (odometer_km >= start_km and start_km >= 0 and prior_km >= 0
        and new_start_km >= 0 and prior_km + odometer_km - start_km <= 2000000),
    constraint vehicle_swap_damages_total_check check (damages_total is not null and damages_total >= 0
        and damages_total <= 200000),
    constraint vehicle_swap_vehicles_check check (old_vehicle_id <> new_vehicle_id),
    constraint vehicle_swap_old_status_check check (old_vehicle_status in ('IN_STOCK', 'IN_SERVICE'))
);
create index vehicle_swap_contract_idx on vehicle_swap (contract_id, recorded_at);

create table vehicle_swap_damage (
    swap_id     uuid          not null references vehicle_swap (id),
    position    integer       not null,
    description varchar(200)  not null,
    amount      numeric(19,2) not null,
    constraint vehicle_swap_damage_amount_check check (amount is not null and amount > 0 and amount <= 20000),
    primary key (swap_id, position)
);
