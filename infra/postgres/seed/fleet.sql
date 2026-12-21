-- Demo vehicles (scripts/infra.sh seed), tenant acme. V1 columns only; idempotent by fixed id, vin unique index also skips.
-- tenant_id takes its default from this setting (V9); the superuser running the seed skips row-level security
select set_config('app.tenant_id', 'acme', false);
insert into vehicle (id, vin, make, model, year, list_price, mileage_km, status, version, created_at) values
  ('5eed0000-0000-4000-8000-000000000001', 'SEED0000000000001', 'Volkswagen',    'Golf',     2024, 32990.00,     0, 'IN_STOCK',   0, '2026-01-01T00:00:00Z'),
  ('5eed0000-0000-4000-8000-000000000002', 'SEED0000000000002', 'Skoda',         'Octavia',  2024, 29900.00,   120, 'IN_STOCK',   0, '2026-01-01T00:00:00Z'),
  ('5eed0000-0000-4000-8000-000000000003', 'SEED0000000000003', 'BMW',           '320d',     2025, 48500.00,    50, 'IN_STOCK',   0, '2026-01-01T00:00:00Z'),
  ('5eed0000-0000-4000-8000-000000000004', 'SEED0000000000004', 'Audi',          'A4',       2023, 44900.00,  8500, 'IN_STOCK',   0, '2026-01-01T00:00:00Z'),
  ('5eed0000-0000-4000-8000-000000000005', 'SEED0000000000005', 'Toyota',        'Corolla',  2025, 27500.00,     0, 'IN_STOCK',   0, '2026-01-01T00:00:00Z'),
  ('5eed0000-0000-4000-8000-000000000006', 'SEED0000000000006', 'Renault',       'Clio',     2024, 18500.00,  3200, 'IN_STOCK',   0, '2026-01-01T00:00:00Z'),
  ('5eed0000-0000-4000-8000-000000000007', 'SEED0000000000007', 'Tesla',         'Model 3',  2025, 42990.00,    15, 'IN_STOCK',   0, '2026-01-01T00:00:00Z'),
  ('5eed0000-0000-4000-8000-000000000008', 'SEED0000000000008', 'Ford',          'Focus',    2022, 23900.00, 41000, 'IN_SERVICE', 0, '2026-01-01T00:00:00Z'),
  ('5eed0000-0000-4000-8000-000000000009', 'SEED0000000000009', 'Opel',          'Astra',    2021, 21500.00, 66000, 'IN_SERVICE', 0, '2026-01-01T00:00:00Z'),
  ('5eed0000-0000-4000-8000-000000000010', 'SEED0000000000010', 'Mercedes-Benz', 'C 200',    2021, 64900.00, 80000, 'SOLD',       0, '2026-01-01T00:00:00Z')
on conflict do nothing;

do $$
begin
  if (select count(*) from vehicle where id in (
        '5eed0000-0000-4000-8000-000000000001', '5eed0000-0000-4000-8000-000000000002',
        '5eed0000-0000-4000-8000-000000000003', '5eed0000-0000-4000-8000-000000000004',
        '5eed0000-0000-4000-8000-000000000005', '5eed0000-0000-4000-8000-000000000006',
        '5eed0000-0000-4000-8000-000000000007', '5eed0000-0000-4000-8000-000000000008',
        '5eed0000-0000-4000-8000-000000000009', '5eed0000-0000-4000-8000-000000000010')) <> 10 then
    raise exception 'seed incomplete: a foreign row blocks a demo vehicle (vin clash?)';
  end if;
end $$;
