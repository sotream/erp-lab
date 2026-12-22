-- ADR 0027: the registry of tenants. Not tenant data, so no row-level security; the gateway reads it for every
-- request and the admin API only ever touches the caller's own row.
create table tenant (
    id         text primary key check (id ~ '^[a-z][a-z0-9-]{1,31}$'),
    name       text not null check (char_length(name) between 1 and 60 and name = btrim(name)),
    accent     text not null default 'terracotta'
               check (accent in ('terracotta', 'ocean', 'forest', 'plum', 'slate')),
    initials   text not null check (initials ~ '^[A-Z0-9]{1,3}$'),
    updated_at timestamptz not null default now()
);

insert into tenant (id, name, initials) values
    ('acme', 'Acme Leasing', 'AL'),
    ('beta', 'Beta Fleet', 'BF');
