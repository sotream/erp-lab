-- ADR 0028: the accent is a preset slug or a custom colour.
alter table tenant drop constraint tenant_accent_check;
alter table tenant add constraint tenant_accent_check
    check (accent in ('terracotta', 'ocean', 'forest', 'plum', 'slate') or accent ~ '^#[0-9a-f]{6}$');
