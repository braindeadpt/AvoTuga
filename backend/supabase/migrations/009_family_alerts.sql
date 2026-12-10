-- ============================================================================
-- 009 — Family alerts
--
-- 1. elder_alerts: one row when the grandparent says something worrying on the
--    phone (a fall, feeling ill, being lost, someone asking for money or
--    codes). The family apps read the rows and mark them seen.
-- 2. elder_alert_raise: how the phone writes one. The phone sends only the
--    kind of alert, never the words that were said, and the database writes a
--    FIXED sentence for that kind. At most one row per elder and sentence every
--    10 minutes, so with six sentences a caller can add at most 6 rows per
--    family elder every 10 minutes, and never any text of its own.
--
-- Same trust model as 002: the anon key ships inside the apps and works like a
-- family password. It can read and mark alerts of the family in 002, and raise
-- new ones only through the function below (there is no insert policy, so a
-- direct insert with that key is refused).
--
-- Safe to run more than once.
-- ============================================================================

create table if not exists public.elder_alerts (
    id uuid primary key default gen_random_uuid(),
    elder_id text not null references public.elders(id) on delete cascade,
    kind text not null default 'otro'
        check (kind in ('caida', 'salud', 'perdido', 'estafa', 'otro')),
    message text not null default '',
    created_at timestamptz not null default now(),
    seen_at timestamptz
);
create index if not exists elder_alerts_elder_created on public.elder_alerts (elder_id, created_at desc);
alter table public.elder_alerts enable row level security;

-- The family apps (anon key, family of 002 only) read alerts and mark them seen.
drop policy if exists pilot_alerts_select on public.elder_alerts;
create policy pilot_alerts_select on public.elder_alerts
    for select to anon, authenticated
    using (public.abuelo_is_pilot_elder(elder_id));

drop policy if exists pilot_alerts_update on public.elder_alerts;
create policy pilot_alerts_update on public.elder_alerts
    for update to anon, authenticated
    using (public.abuelo_is_pilot_elder(elder_id))
    with check (public.abuelo_is_pilot_elder(elder_id));

-- The apps only ever send {"seen_at": ...}. Only that column may change: the kind, the
-- sentence, the grandparent and the time stay as the server wrote them, so a leaked
-- public key can neither rewrite an alert nor move created_at to reopen the 10-minute cap.
grant select on public.elder_alerts to anon, authenticated;
revoke update on public.elder_alerts from anon, authenticated;
grant update (seen_at) on public.elder_alerts to anon, authenticated;

-- Writes one alert with a fixed sentence. Returns true when a row was written and
-- false when the same sentence was already written for that elder in the last
-- 10 minutes. Errors: 42501 for an elder outside the family, 22023 for an unknown kind.
create or replace function public.elder_alert_raise(
    p_elder_id text, p_kind text, p_serious boolean default false)
returns boolean
language plpgsql
security definer
set search_path = public
as $$
declare
    v_serious boolean := coalesce(p_serious, false);
    v_message text;
begin
    if p_elder_id is null or not public.abuelo_is_pilot_elder(p_elder_id) then
        raise exception 'unknown elder' using errcode = '42501';
    end if;
    if p_kind is null or p_kind not in ('caida', 'salud', 'perdido', 'estafa') then
        raise exception 'unknown alert kind' using errcode = '22023';
    end if;
    v_message := case
        when p_kind = 'caida' and v_serious then 'Disse no telemóvel que caiu e não se consegue levantar.'
        when p_kind = 'caida' then 'Disse no telemóvel que caiu.'
        when p_kind = 'salud' and v_serious then 'Disse no telemóvel que se sente muito mal.'
        when p_kind = 'salud' then 'Disse no telemóvel que se sente mal.'
        when p_kind = 'perdido' then 'Disse no telemóvel que se perdeu.'
        else 'Disse no telemóvel que alguém lhe pede dinheiro ou códigos.'
    end;
    -- One writer per elder at a time, so two calls in parallel cannot both pass the check.
    perform pg_advisory_xact_lock(hashtext('elder_alert:' || p_elder_id));
    if exists (
        select 1 from public.elder_alerts
        where elder_id = p_elder_id
          and kind = p_kind
          and message = v_message
          and created_at > now() - interval '10 minutes'
    ) then
        return false;
    end if;
    insert into public.elder_alerts (elder_id, kind, message) values (p_elder_id, p_kind, v_message);
    return true;
end;
$$;

revoke all on function public.elder_alert_raise(text, text, boolean) from public;
grant execute on function public.elder_alert_raise(text, text, boolean) to anon, authenticated;
