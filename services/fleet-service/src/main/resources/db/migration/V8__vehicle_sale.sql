-- Sale for a buyout (design D7). Explicit "is not null" branches: a CHECK passes on NULL. Only a SOLD car carries a sale.
alter table vehicle add column sold_contract_id uuid, add column sold_on date;
alter table vehicle add constraint vehicle_sale_shape_check
    check ((sold_contract_id is null and sold_on is null)
        or (sold_contract_id is not null and sold_on is not null and status = 'SOLD'));
