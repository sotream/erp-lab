-- Demo customers (scripts/infra.sh seed). Derived keys are ASCII literals computed as Customer.java does
-- (lower-cased email, last+first name, company name; registration without spaces, upper-cased).
-- tenant_id takes its default from this setting (V3); the superuser running the seed skips row-level security
select set_config('app.tenant_id', 'acme', false);
insert into customer (id, kind, first_name, last_name, date_of_birth, company_name, registration_number,
                      registration_key, email, email_key, sort_name, registered_at, version) values
  ('5eed0000-0000-4000-8000-0000000000c1', 'PERSON', 'Anna', 'Becker', '1988-03-14', null, null, null,
   'anna.becker@seed.example.com', 'anna.becker@seed.example.com', 'becker anna', '2026-01-01T00:00:00Z', 0),
  ('5eed0000-0000-4000-8000-0000000000c2', 'PERSON', 'Jonas', 'Weber', '1979-11-02', null, null, null,
   'jonas.weber@seed.example.com', 'jonas.weber@seed.example.com', 'weber jonas', '2026-01-01T00:00:00Z', 0),
  ('5eed0000-0000-4000-8000-0000000000c3', 'PERSON', 'Maria', 'Schmidt', '1992-07-25', null, null, null,
   'maria.schmidt@seed.example.com', 'maria.schmidt@seed.example.com', 'schmidt maria', '2026-01-01T00:00:00Z', 0),
  ('5eed0000-0000-4000-8000-0000000000c4', 'PERSON', 'Lukas', 'Fischer', '1985-01-30', null, null, null,
   'lukas.fischer@seed.example.com', 'lukas.fischer@seed.example.com', 'fischer lukas', '2026-01-01T00:00:00Z', 0),
  ('5eed0000-0000-4000-8000-0000000000c5', 'COMPANY', null, null, null, 'Nordlicht Logistik GmbH', 'HRB 10101',
   'HRB10101', 'nordlicht@seed.example.com', 'nordlicht@seed.example.com', 'nordlicht logistik gmbh', '2026-01-01T00:00:00Z', 0),
  ('5eed0000-0000-4000-8000-0000000000c6', 'COMPANY', null, null, null, 'Rheinblick Bau AG', 'HRB 20202',
   'HRB20202', 'rheinblick@seed.example.com', 'rheinblick@seed.example.com', 'rheinblick bau ag', '2026-01-01T00:00:00Z', 0)
on conflict do nothing;

do $$
begin
  if (select count(*) from customer where id in (
        '5eed0000-0000-4000-8000-0000000000c1', '5eed0000-0000-4000-8000-0000000000c2',
        '5eed0000-0000-4000-8000-0000000000c3', '5eed0000-0000-4000-8000-0000000000c4',
        '5eed0000-0000-4000-8000-0000000000c5', '5eed0000-0000-4000-8000-0000000000c6')) <> 6 then
    raise exception 'seed incomplete: a foreign row blocks a demo customer (email or registration clash?)';
  end if;
end $$;
