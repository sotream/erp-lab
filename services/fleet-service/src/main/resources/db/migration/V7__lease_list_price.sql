-- Lease list price (design D1). Explicit "is not null" branches: a CHECK passes on NULL.
alter table vehicle add column lease_list_price numeric(19,2);
update vehicle v set lease_list_price = coalesce(
    (select o.list_price from vehicle_swap s join vehicle o on o.id = s.old_vehicle_id
      where s.contract_id = v.contract_id order by s.recorded_at, s.id limit 1),
    v.list_price)
  where v.status = 'LEASED';
alter table vehicle add constraint vehicle_lease_list_price_check
    check ((status = 'LEASED' and lease_list_price is not null and lease_list_price > 0)
        or (status <> 'LEASED' and lease_list_price is null));
