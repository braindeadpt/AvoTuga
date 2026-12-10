-- ============================================================================
-- AvôTuga: lista de espera de AvôTuga Plus y del teléfono ya preparado
--
-- Pega este script entero en el SQL Editor de un proyecto NUEVO de Supabase y
-- pulsa "Run". Se puede ejecutar varias veces sin romper nada (idempotente).
--
-- Qué crea:
--   public.waitlist          una fila por persona: correo, teléfono o los dos, y qué
--                            le interesa (Plus, el móvil listo o los dos)
--   public.waitlist_interest_requests  lo que pide después quien ya estaba apuntado
--                            (por ejemplo, Plus además del móvil listo), sin tocar su fila
--   public.waitlist_admins   correos que pueden ver la lista desde /admin/
--   public.waitlist_attempts intentos de las últimas 24 h (para frenar abusos;
--                            sin la IP: solo una huella hecha con una sal secreta)
--   public.join_waitlist()          apuntarse (la usa la web pública)
--   public.waitlist_admin_list()    ver la lista (solo administradores)
--   public.waitlist_admin_delete()  borrar a alguien (peticiones de baja)
--   public.waitlist_admin_drop_requests()  quitar lo que alguien «pidió después»
--   dos tareas de pg_cron   borran los intentos de más de 24 h y las altas de más de 12 meses
--
-- Seguridad: la web solo lleva la clave pública (anon / publishable). Esa clave
-- NO puede leer ni tocar las tablas: solo puede llamar a estas funciones.
-- Las funciones comprueban todo por su cuenta.
-- ============================================================================

-- 1. Tablas ------------------------------------------------------------------

create table if not exists public.waitlist (
    id              uuid primary key default gen_random_uuid(),
    created_at      timestamptz not null default now(),
    updated_at      timestamptz not null default now(),
    email           text unique
                    check (email = lower(email) and char_length(email) between 3 and 254),
    phone           text unique
                    check (phone ~ '^\+[1-9][0-9]{7,14}$'),
    contact_pref    text check (contact_pref in ('correo', 'llamada', 'whatsapp')),
    name            text check (char_length(name) <= 80),
    province        text check (char_length(province) <= 60),
    for_whom        text check (for_whom in ('madre_padre', 'abuela_abuelo', 'otra_persona')),
    has_android     text check (has_android in ('usa_el_suyo', 'quiere_uno_nuevo', 'no_lo_se')),
    source          text check (char_length(source) <= 60),
    interests       text[] not null default '{movil_listo}'
                    check (cardinality(interests) between 1 and 2
                           and interests <@ array['plus', 'movil_listo']::text[]),
    consent_at      timestamptz not null default now(),
    consent_version text not null,
    constraint waitlist_email_or_phone check (email is not null or phone is not null)
);

-- Si la tabla ya existía de la primera versión (solo correo), se pone al día.
alter table public.waitlist add column if not exists phone text unique
    check (phone ~ '^\+[1-9][0-9]{7,14}$');
alter table public.waitlist add column if not exists contact_pref text
    check (contact_pref in ('correo', 'llamada', 'whatsapp'));
alter table public.waitlist alter column email drop not null;
-- La v3 añade qué le interesa a cada persona. Quien se apuntó antes lo hizo en la lista
-- del móvil ya preparado, así que se queda con eso.
alter table public.waitlist add column if not exists interests text[] not null default '{movil_listo}'
    check (cardinality(interests) between 1 and 2
           and interests <@ array['plus', 'movil_listo']::text[]);
do $$
begin
    if not exists (select 1 from pg_constraint
                    where conname = 'waitlist_email_or_phone'
                      and conrelid = 'public.waitlist'::regclass) then
        alter table public.waitlist add constraint waitlist_email_or_phone
            check (email is not null or phone is not null);
    end if;
end;
$$;

comment on table public.waitlist is
    'Lista de espera de AvôTuga Plus y del teléfono ya preparado. Nadie paga nada hasta que esté listo.';
comment on column public.waitlist.interests is
    'Qué le interesa: plus (para un móvil que ya tiene), movil_listo (el teléfono ya preparado) o los dos.';
comment on column public.waitlist.phone is
    'Teléfono en formato internacional (+34600111222). Los móviles españoles de 9 cifras se guardan con +34.';
comment on column public.waitlist.consent_version is
    'Versión del texto de consentimiento que aceptó la persona (v2-2026-12: solo el móvil listo; v3-2026-12: Plus y móvil listo).';

create index if not exists waitlist_created_at_idx on public.waitlist (created_at desc);

-- Quien ya estaba apuntado y vuelve a apuntarse marcando algo que no tenía.
-- Su fila no se toca (nadie puede cambiar los datos de otra persona); la petición se guarda
-- aparte, con su fecha y la versión del aviso que aceptó. Se borra sola al borrar su fila.
create table if not exists public.waitlist_interest_requests (
    waitlist_id     uuid not null references public.waitlist (id) on delete cascade,
    interest        text not null check (interest in ('plus', 'movil_listo')),
    requested_at    timestamptz not null default now(),
    consent_version text not null,
    primary key (waitlist_id, interest)
);

comment on table public.waitlist_interest_requests is
    'Lo que pidió después alguien que ya estaba en la lista. Cualquiera que sepa su correo o su teléfono puede pedirlo: confírmalo al escribirle.';

create table if not exists public.waitlist_admins (
    email text primary key check (email = lower(email))
);

comment on table public.waitlist_admins is
    'Correos que pueden ver la lista de espera desde la página /admin/. Se rellena a mano.';

-- Nadie entra directamente a las tablas desde la web: ni anon ni authenticated.
-- RLS activado y sin políticas = cerrado también si alguien añadiera permisos.
alter table public.waitlist                    enable row level security;
alter table public.waitlist_interest_requests enable row level security;
alter table public.waitlist_admins            enable row level security;
revoke all on table public.waitlist                    from public, anon, authenticated;
revoke all on table public.waitlist_interest_requests from public, anon, authenticated;
revoke all on table public.waitlist_admins            from public, anon, authenticated;

-- Freno contra abusos. Cada intento guarda la hora y una huella de quien lo hace:
-- sha256(sal secreta + IP). La IP no se guarda y la sal no sale nunca de la base de datos,
-- pero quien tenga acceso a la base de datos podría llegar a la IP probando todas: es un dato
-- seudonimizado, no anónimo. Por eso los intentos se borran al cabo de un día (sección 5).
create table if not exists public.waitlist_salt (
    id   boolean primary key default true check (id),
    salt text not null default md5(gen_random_uuid()::text || clock_timestamp()::text)
);
insert into public.waitlist_salt (id) values (true) on conflict do nothing;

create table if not exists public.waitlist_attempts (
    id     bigint generated always as identity primary key,
    at     timestamptz not null default now(),
    client text not null
);
create index if not exists waitlist_attempts_at_idx     on public.waitlist_attempts (at);
create index if not exists waitlist_attempts_client_idx on public.waitlist_attempts (client, at);

alter table public.waitlist_salt     enable row level security;
alter table public.waitlist_attempts enable row level security;
revoke all on table public.waitlist_salt     from public, anon, authenticated;
revoke all on table public.waitlist_attempts from public, anon, authenticated;


-- 2. Apuntarse -----------------------------------------------------------------
-- Devuelve "ok", "invalid" o "busy".
-- Hace falta un correo, un teléfono o los dos.
-- "ok" también si el correo o el teléfono ya estaban apuntados: nunca se revela quién está en la lista.

-- Las versiones anteriores tenían otros parámetros: se quitan para que no queden dos funciones con el mismo nombre.
drop function if exists public.join_waitlist(text, text, text, text, text, text, boolean, text);
drop function if exists public.join_waitlist(text, text, text, text, text, text, text, text, boolean, text);

create or replace function public.join_waitlist(
    p_email        text    default null,
    p_phone        text    default null,
    p_contact_pref text    default null,
    p_name         text    default null,
    p_province    text    default null,
    p_for_whom    text    default null,
    p_has_android text    default null,
    p_source      text    default null,
    p_consent     boolean default false,
    p_website     text    default null,  -- campo trampa: las personas lo dejan vacío
    p_interests   text[]  default null,  -- 'plus', 'movil_listo' o los dos; sin dato = la web antigua (móvil listo)
    p_consent_version text default null  -- versión del aviso que vio; sin dato = v2-2026-12
)
returns text
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_email    text;
    v_phone    text;
    v_pref     text;
    v_name     text;
    v_province text;
    v_for      text;
    v_android  text;
    v_source   text;
    v_recent   integer;
    v_mine     integer;
    v_hdrs     json;
    v_ip       text;
    v_client   text;
    v_interests text[];
    v_consent_version text;
    v_inserted integer;
begin
    -- Campo trampa relleno: es un robot. Decimos "ok" y no guardamos nada.
    if coalesce(btrim(p_website), '') <> '' then
        return 'ok';
    end if;

    -- Cortes rápidos antes de trabajar con textos enormes.
    if char_length(coalesce(p_email, '')) > 320
       or char_length(coalesce(p_phone, '')) > 40
       or char_length(coalesce(p_contact_pref, '')) > 20
       or char_length(coalesce(p_name, '')) > 200
       or char_length(coalesce(p_province, '')) > 200
       or char_length(coalesce(p_source, '')) > 200
       or char_length(coalesce(p_for_whom, '')) > 40
       or char_length(coalesce(p_has_android, '')) > 40
       or char_length(coalesce(p_consent_version, '')) > 20
       or coalesce(cardinality(p_interests), 0) > 4
       or exists (select 1 from unnest(p_interests) as i where char_length(i) > 20) then
        return 'invalid';
    end if;

    -- Hay que aceptar el aviso de privacidad.
    if p_consent is not true then
        return 'invalid';
    end if;

    -- Freno contra abusos, antes de mirar los datos:
    --   * cada persona (huella de su IP): 10 intentos cada 10 minutos;
    --   * entre todos: 600 intentos cada 10 minutos.
    -- Se cuentan intentos, no altas: apuntarse de nuevo con un correo que ya está
    -- cuenta igual que uno nuevo, así la respuesta nunca revela quién está en la lista.
    -- Los intentos rechazados por el límite personal no cuentan para el de todos,
    -- para que una sola persona no pueda bloquear la lista a los demás.
    perform pg_advisory_xact_lock(482301);
    delete from public.waitlist_attempts a where a.at < now() - interval '24 hours';

    begin
        v_hdrs := nullif(current_setting('request.headers', true), '')::json;
    exception when others then
        v_hdrs := null;
    end;
    -- cf-connecting-ip la pone el proxy de Supabase y no se puede falsear desde fuera.
    v_ip := coalesce(nullif(btrim(v_hdrs ->> 'cf-connecting-ip'), ''),
                     nullif(btrim(split_part(v_hdrs ->> 'x-forwarded-for', ',', 1)), ''),
                     'desconocido');
    select encode(sha256(convert_to(s.salt || '|' || v_ip, 'UTF8')), 'hex')
      into v_client
      from public.waitlist_salt s
     where s.id;

    select count(*) into v_mine
      from public.waitlist_attempts a
     where a.client = v_client and a.at > now() - interval '10 minutes';
    if v_mine >= 10 then
        return 'busy';
    end if;

    select count(*) into v_recent
      from public.waitlist_attempts a
     where a.at > now() - interval '10 minutes';
    if v_recent >= 600 then
        return 'busy';
    end if;

    insert into public.waitlist_attempts (client) values (v_client);

    -- Correo (opcional): sin espacios alrededor y en minúsculas; vacío = sin correo.
    v_email := nullif(lower(regexp_replace(coalesce(p_email, ''), '^[[:space:]]+|[[:space:]]+$', '', 'g')), '');
    if v_email is not null and (
          char_length(v_email) > 254
       or v_email !~ '^[a-z0-9._%+''-]{1,64}@([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63}$'
       or v_email ~ '\.\.'
       or v_email ~ '^\.'
       or v_email ~ '\.@') then
        return 'invalid';
    end if;

    -- Teléfono (opcional): fuera espacios, puntos, guiones, barras y paréntesis;
    -- 00 delante = +; 9 cifras que empiezan por 6, 7, 8 o 9 = número español (+34).
    -- Se guarda siempre en formato internacional: +34600111222.
    v_phone := nullif(regexp_replace(coalesce(p_phone, ''), '[[:space:]()./-]', '', 'g'), '');
    if v_phone is not null then
        if v_phone ~ '^00' then
            v_phone := '+' || substr(v_phone, 3);
        end if;
        if v_phone ~ '^[6789][0-9]{8}$' then
            v_phone := '+34' || v_phone;
        end if;
        if v_phone !~ '^\+[1-9][0-9]{7,14}$'
           or (v_phone ~ '^\+34' and v_phone !~ '^\+34[6789][0-9]{8}$') then
            return 'invalid';
        end if;
    end if;

    if v_email is null and v_phone is null then
        return 'invalid';
    end if;

    -- Cómo prefiere que le contactemos (opcional), y que tenga sentido con lo que ha dejado.
    v_pref := nullif(btrim(coalesce(p_contact_pref, '')), '');
    if v_pref is not null and (
          v_pref not in ('correo', 'llamada', 'whatsapp')
       or (v_pref = 'correo' and v_email is null)
       or (v_pref in ('llamada', 'whatsapp') and v_phone is null)) then
        return 'invalid';
    end if;

    -- Campos opcionales: espacios y caracteres raros fuera; vacío = sin dato.
    v_name     := nullif(btrim(regexp_replace(coalesce(p_name, ''),     '[[:space:][:cntrl:]]+', ' ', 'g')), '');
    v_province := nullif(btrim(regexp_replace(coalesce(p_province, ''), '[[:space:][:cntrl:]]+', ' ', 'g')), '');
    v_source   := nullif(btrim(regexp_replace(coalesce(p_source, ''),   '[[:space:][:cntrl:]]+', ' ', 'g')), '');
    v_for      := nullif(btrim(coalesce(p_for_whom, '')), '');
    v_android  := nullif(btrim(coalesce(p_has_android, '')), '');

    if char_length(coalesce(v_name, '')) > 80
       or char_length(coalesce(v_province, '')) > 60
       or char_length(coalesce(v_source, '')) > 60
       or (v_for is not null and v_for not in ('madre_padre', 'abuela_abuelo', 'otra_persona'))
       or (v_android is not null and v_android not in ('usa_el_suyo', 'quiere_uno_nuevo', 'no_lo_se')) then
        return 'invalid';
    end if;

    -- Qué le interesa. La web antigua no lo manda: era la lista del móvil ya preparado.
    -- La nueva manda uno o los dos, sin repetir y sin valores desconocidos.
    if p_interests is null then
        v_interests := array['movil_listo'];
    else
        select coalesce(array_agg(distinct i order by i), '{}')
          into v_interests
          from unnest(p_interests) as i;
        if cardinality(v_interests) not between 1 and 2
           or not (v_interests <@ array['plus', 'movil_listo']::text[]) then
            return 'invalid';
        end if;
    end if;

    v_consent_version := coalesce(nullif(btrim(p_consent_version), ''), 'v2-2026-12');
    if v_consent_version not in ('v2-2026-12', 'v3-2026-12') then
        return 'invalid';
    end if;
    -- El aviso v2 solo hablaba del móvil listo: para Plus hace falta haber visto el v3.
    if 'plus' = any (v_interests) and v_consent_version <> 'v3-2026-12' then
        return 'invalid';
    end if;

    -- Una fila por correo y por teléfono. Si alguno ya estaba, su fila no se toca:
    -- así nadie puede cambiar los datos de otra persona escribiendo su correo o su número.
    insert into public.waitlist
           (email, phone, contact_pref, name, province, for_whom, has_android, source, interests,
            consent_at, consent_version)
    values (v_email, v_phone, v_pref, v_name, v_province, v_for, v_android, coalesce(v_source, 'directo'),
            v_interests, now(), v_consent_version)
    on conflict do nothing;
    get diagnostics v_inserted = row_count;

    -- Ya estaba apuntado: si ha marcado algo que su fila no tenía, se guarda aparte.
    -- Lo demás que haya escrito ahora (otro nombre, otro teléfono...) no se guarda.
    -- Solo con el aviso v3, que es el que explica que esto se guarda.
    -- Si su fila se borra justo a la vez (baja o limpieza de 12 meses), no se guarda nada y
    -- la respuesta sigue siendo "ok": un error aquí revelaría que estaba en la lista.
    if v_inserted = 0 and v_consent_version = 'v3-2026-12' then
        begin
            insert into public.waitlist_interest_requests (waitlist_id, interest, consent_version)
            select w.id, i, v_consent_version
              from public.waitlist w
             cross join unnest(v_interests) as i
             where (w.email = v_email or w.phone = v_phone)
               and not (i = any (w.interests))
            on conflict do nothing;
        exception when foreign_key_violation then
            null;
        end;
    end if;

    return 'ok';
end;
$$;


-- 3. Administración ------------------------------------------------------------
-- Solo para usuarios con sesión cuyo correo esté en public.waitlist_admins y
-- que hayan confirmado ese correo (se mira la cuenta real, no solo el token).
-- A cualquier otro se le responde con un error 42501 y sin datos.

create or replace function public.waitlist_is_admin()
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
    select exists (
        select 1
          from auth.users u
          join public.waitlist_admins a on a.email = lower(u.email)
         where u.id = auth.uid()
           and u.email_confirmed_at is not null
           and a.email = lower(coalesce(auth.jwt() ->> 'email', ''))
    );
$$;

create or replace function public.waitlist_admin_list()
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
begin
    if not public.waitlist_is_admin() then
        raise exception 'Esta cuenta no tiene acceso' using errcode = '42501';
    end if;

    return coalesce((
        select jsonb_agg(jsonb_build_object(
                   'id',          w.id,
                   'created_at',  w.created_at,
                   'email',       w.email,
                   'phone',       w.phone,
                   'contact_pref', w.contact_pref,
                   'name',        w.name,
                   'province',    w.province,
                   'for_whom',    w.for_whom,
                   'has_android', w.has_android,
                   'source',      w.source,
                   'interests',   to_jsonb(w.interests),
                   'added_interests', coalesce((
                       select jsonb_agg(r.interest order by r.interest)
                         from public.waitlist_interest_requests r
                        where r.waitlist_id = w.id), '[]'::jsonb),
                   'added_at', (
                       select max(r.requested_at)
                         from public.waitlist_interest_requests r
                        where r.waitlist_id = w.id)
               ) order by w.created_at desc, w.id)
          from public.waitlist w
    ), '[]'::jsonb);
end;
$$;

create or replace function public.waitlist_admin_delete(p_id uuid)
returns boolean
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_count integer;
begin
    if not public.waitlist_is_admin() then
        raise exception 'Esta cuenta no tiene acceso' using errcode = '42501';
    end if;

    delete from public.waitlist w where w.id = p_id;
    get diagnostics v_count = row_count;
    return v_count > 0;
end;
$$;


-- Quita lo que alguien «pidió después» (por ejemplo, si al escribirle dice que no lo pidió él).
-- Su alta sigue en la lista. Devuelve cuántas peticiones se han quitado.
create or replace function public.waitlist_admin_drop_requests(p_id uuid)
returns integer
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_count integer;
begin
    if not public.waitlist_is_admin() then
        raise exception 'Esta cuenta no tiene acceso' using errcode = '42501';
    end if;

    delete from public.waitlist_interest_requests r where r.waitlist_id = p_id;
    get diagnostics v_count = row_count;
    return v_count;
end;
$$;


-- 4. Permisos de las funciones -------------------------------------------------
-- Por defecto Supabase deja ejecutar todo a todos: lo cerramos y abrimos solo lo justo.

revoke all on function public.join_waitlist(text, text, text, text, text, text, text, text, boolean, text, text[], text)
    from public, anon, authenticated;
revoke all on function public.waitlist_is_admin()         from public, anon, authenticated;
revoke all on function public.waitlist_admin_list()       from public, anon, authenticated;
revoke all on function public.waitlist_admin_delete(uuid) from public, anon, authenticated;
revoke all on function public.waitlist_admin_drop_requests(uuid) from public, anon, authenticated;

grant execute on function public.join_waitlist(text, text, text, text, text, text, text, text, boolean, text, text[], text)
    to anon, authenticated;
grant execute on function public.waitlist_admin_list()       to authenticated;
grant execute on function public.waitlist_admin_delete(uuid) to authenticated;
grant execute on function public.waitlist_admin_drop_requests(uuid) to authenticated;

-- Que la API vea los cambios ya mismo.
notify pgrst, 'reload schema';


-- 5. Limpieza automática ------------------------------------------------------
-- Cumple lo que promete el aviso de privacidad sin depender de que te acuerdes:
--   * cada hora se borran los intentos de más de 24 h (las huellas de IP);
--   * cada noche se borran las altas de más de 12 meses (y con ellas lo que pidieron después).
-- Usa pg_cron, que Supabase trae (Integrations > Cron). Volver a ejecutar el script
-- solo pone al día las dos tareas. Si no se pueden crear aquí (no hay pg_cron, no está
-- cargado o esta no es su base de datos), sale un aviso (NOTICE), el resto del script se
-- aplica igual y tendrás que borrar a mano (ver el README).

do $do$
begin
    if not exists (select 1 from pg_available_extensions where name = 'pg_cron')
       or current_setting('cron.database_name', true) is distinct from current_database() then
        raise notice 'Sin pg_cron en esta base de datos: no se han creado las tareas de limpieza.';
        return;
    end if;
    begin
        create extension if not exists pg_cron with schema pg_catalog;
        perform cron.schedule('avotuga-lista-intentos-24h', '17 * * * *',
            $job$delete from public.waitlist_attempts where at < now() - interval '24 hours'$job$);
        perform cron.schedule('avotuga-lista-altas-12-meses', '23 3 * * *',
            $job$delete from public.waitlist where created_at < now() - interval '12 months'$job$);
    exception when others then
        raise notice 'No se han podido crear las tareas de limpieza: %', sqlerrm;
    end;
end;
$do$;


-- 6. Tu correo de administrador ------------------------------------------------
-- Quita los dos guiones del principio, pon TU correo y ejecuta solo esa línea.
-- Debe ser el mismo correo con el que entrarás en /admin/.
--
-- insert into public.waitlist_admins (email) values (lower('tu-correo@ejemplo.com')) on conflict do nothing;
