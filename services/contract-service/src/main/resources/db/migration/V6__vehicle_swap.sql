create table contract_vehicle_swap (
    swap_id        uuid primary key,
    contract_id    uuid        not null references contract (id),
    old_vehicle_id uuid        not null,
    old_vin        varchar(17) not null,
    new_vehicle_id uuid        not null,
    new_vin        varchar(17) not null,
    swap_date      date        not null,
    odometer_km    integer     not null,
    new_start_km   integer     not null,
    swapped_at     timestamptz not null,
    constraint contract_vehicle_swap_km_check check (odometer_km is not null and new_start_km is not null
        and odometer_km between 0 and 2000000 and new_start_km between 0 and 2000000),
    constraint contract_vehicle_swap_vehicles_check check (old_vehicle_id <> new_vehicle_id)
);
create index contract_vehicle_swap_contract_idx on contract_vehicle_swap (contract_id, swapped_at);
