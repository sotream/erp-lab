-- The contract that holds a LEASED vehicle (design D6); no LEASED row can exist before this migration.
alter table vehicle add column contract_id uuid;
alter table vehicle add constraint vehicle_holder_check check ((status = 'LEASED') = (contract_id is not null));
