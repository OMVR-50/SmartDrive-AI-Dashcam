-- =====================================================================
-- Forthing Dash-Cam V9 cloud – Supabase
-- Run ALL of this once in: Supabase → SQL Editor → New query → Run.
-- Safe to run again (idempotent). Fixes:
--   * "Could not find the table 'public.licenses' in the schema cache"
--   * radar report "HTTP 404" / "community server error"
-- =====================================================================

-- ---------- tables ----------------------------------------------------
create table if not exists public.admins (
  user_id uuid primary key references auth.users(id) on delete cascade,
  email text
);

create table if not exists public.config_versions (
  id bigint generated always as identity primary key,
  created_at timestamptz default now(),
  config jsonb not null,
  note text,
  admin_email text
);

create table if not exists public.devices (
  device_id text primary key,
  first_seen timestamptz default now(),
  last_seen timestamptz default now(),
  app_version text,
  model text
);

create table if not exists public.licenses (
  device_id text primary key,
  tier text not null check (tier in ('free','premium','developer')),
  expires_at timestamptz,
  note text,
  updated_at timestamptz default now(),
  updated_by text
);

create table if not exists public.admin_log (
  id bigint generated always as identity primary key,
  created_at timestamptz default now(),
  admin_email text,
  action text,
  detail jsonb
);

create table if not exists public.road_reports (
  id bigint generated always as identity primary key,
  created_at timestamptz default now(),
  lat double precision not null,
  lon double precision not null,
  type text not null check (type in ('camera','mobile','bump')),
  heading double precision
);
-- V9: report ownership (needed for "delete my report" and retry without duplicates)
alter table public.road_reports add column if not exists client_id text;
alter table public.road_reports add column if not exists device_id text;
create unique index if not exists road_reports_client_id_key on public.road_reports(client_id);
create index if not exists road_reports_geo_time on public.road_reports(lat, lon, created_at);
create index if not exists road_reports_device_time on public.road_reports(device_id, created_at);

-- keep licences.updated_at current
create or replace function public.touch_updated_at() returns trigger
language plpgsql as $$ begin new.updated_at = now(); return new; end $$;
drop trigger if exists licenses_touch on public.licenses;
create trigger licenses_touch before update on public.licenses
for each row execute function public.touch_updated_at();

-- ---------- admin check ----------------------------------------------
create or replace function public.is_admin() returns boolean
language sql stable security definer set search_path = public as $$
  select exists (select 1 from public.admins where user_id = auth.uid());
$$;

-- ---------- row level security ----------------------------------------
alter table public.admins enable row level security;
alter table public.config_versions enable row level security;
alter table public.devices enable row level security;
alter table public.licenses enable row level security;
alter table public.admin_log enable row level security;
alter table public.road_reports enable row level security;

drop policy if exists "admin sees self" on public.admins;
create policy "admin sees self" on public.admins for select using (user_id = auth.uid());

drop policy if exists "everyone reads config" on public.config_versions;
create policy "everyone reads config" on public.config_versions for select using (true);
drop policy if exists "only admins publish" on public.config_versions;
create policy "only admins publish" on public.config_versions for insert with check (public.is_admin());

drop policy if exists "admins read devices" on public.devices;
create policy "admins read devices" on public.devices for select using (public.is_admin());
drop policy if exists "admins delete devices" on public.devices;
create policy "admins delete devices" on public.devices for delete using (public.is_admin());

drop policy if exists "admins manage licences" on public.licenses;
create policy "admins manage licences" on public.licenses for all using (public.is_admin()) with check (public.is_admin());

drop policy if exists "admins read log" on public.admin_log;
create policy "admins read log" on public.admin_log for select using (public.is_admin());
drop policy if exists "admins write log" on public.admin_log;
create policy "admins write log" on public.admin_log for insert with check (public.is_admin());

drop policy if exists "read reports" on public.road_reports;
create policy "read reports" on public.road_reports for select using (true);
-- V9: phones no longer insert directly; they use submit_report() below
drop policy if exists "insert reports" on public.road_reports;
drop policy if exists "admins delete reports" on public.road_reports;
create policy "admins delete reports" on public.road_reports for delete using (public.is_admin());

-- ---------- table privileges (explicit, so the API can see the tables) --
grant usage on schema public to anon, authenticated;
revoke all on public.licenses, public.devices, public.admin_log, public.admins from anon;
grant select on public.config_versions to anon, authenticated;
grant insert on public.config_versions to authenticated;
grant select on public.admins to authenticated;
grant select, delete on public.devices to authenticated;
grant select, insert, update, delete on public.licenses to authenticated;
grant select, insert on public.admin_log to authenticated;
grant usage, select on all sequences in schema public to authenticated;
-- road_reports: everyone may read only the public columns (device_id / client_id stay private)
revoke all on public.road_reports from anon, authenticated;
grant select (id, created_at, lat, lon, type, heading) on public.road_reports to anon, authenticated;
grant delete on public.road_reports to authenticated;

-- ---------- RPC: device check-in + own licence ------------------------
create or replace function public.ping_device(p_device text, p_version text, p_model text)
returns json language plpgsql security definer set search_path = public as $$
declare lic public.licenses%rowtype;
begin
  if p_device is null or length(p_device) < 20 or length(p_device) > 80 then
    raise exception 'invalid device';
  end if;
  insert into public.devices(device_id, app_version, model)
  values (p_device, left(p_version, 20), left(p_model, 80))
  on conflict (device_id) do update
    set last_seen = now(), app_version = excluded.app_version, model = excluded.model;
  select * into lic from public.licenses where device_id = p_device;
  if not found or (lic.expires_at is not null and lic.expires_at < now()) then
    return json_build_object('tier', 'free');
  end if;
  return json_build_object('tier', lic.tier, 'expires_at', lic.expires_at);
end $$;

-- ---------- RPC: submit a road report (idempotent, rate-limited) ------
create or replace function public.submit_report(
  p_client_id text, p_device text, p_lat double precision, p_lon double precision,
  p_type text, p_heading double precision default null)
returns bigint language plpgsql security definer set search_path = public as $$
declare v_id bigint;
begin
  if p_client_id is null or length(p_client_id) < 8 or length(p_client_id) > 80 then
    raise exception 'invalid report id';
  end if;
  if p_device is null or length(p_device) < 20 or length(p_device) > 80 then
    raise exception 'invalid device';
  end if;
  if p_type is null or p_type not in ('camera','mobile','bump') then
    raise exception 'invalid report type';
  end if;
  if p_lat is null or p_lon is null or not (p_lat between 21 and 32.5) or not (p_lon between 24 and 37.5) then
    raise exception 'location outside Egypt';
  end if;
  select id into v_id from public.road_reports where client_id = p_client_id;
  if found then
    return v_id;                       -- retry of an already-saved report
  end if;
  if (select count(*) from public.road_reports
      where device_id = p_device and created_at > now() - interval '1 hour') >= 30 then
    raise exception 'too many reports – try again later';
  end if;
  insert into public.road_reports(lat, lon, type, heading, client_id, device_id)
  values (p_lat, p_lon, p_type, p_heading, p_client_id, p_device)
  returning id into v_id;
  return v_id;
end $$;

-- ---------- RPC: delete MY report -------------------------------------
create or replace function public.delete_my_report(p_client_id text, p_device text)
returns integer language plpgsql security definer set search_path = public as $$
declare n integer;
begin
  delete from public.road_reports where client_id = p_client_id and device_id = p_device;
  get diagnostics n = row_count;
  return n;
end $$;

-- ---------- RPC: schema version (used by "Test cloud connection") -----
create or replace function public.forthing_cloud_version() returns integer
language sql stable as $$ select 9 $$;

grant execute on function public.ping_device(text, text, text) to anon, authenticated;
grant execute on function public.submit_report(text, text, double precision, double precision, text, double precision) to anon, authenticated;
grant execute on function public.delete_my_report(text, text) to anon, authenticated;
grant execute on function public.forthing_cloud_version() to anon, authenticated;
grant execute on function public.is_admin() to anon, authenticated;

-- ---------- first live configuration ----------------------------------
insert into public.config_versions (config, note, admin_email)
select '{"features":{"selfie_camera":"free","dual_camera":"free","dvr_live":"free","dvr_sd":"free","radar_alerts":"free","live_reports":"free","mobile_reports":"free","parking":"free","voice":"free","themes":"premium"},"accent":"red","announcement":"","announcement_level":"info","min_version_code":0,"update_url":""}'::jsonb,
       'Initial configuration', 'setup'
where not exists (select 1 from public.config_versions);

-- ---------- refresh the API schema cache (fixes "schema cache" 404) ---
notify pgrst, 'reload schema';

-- =====================================================================
-- STEP 2 (once): make YOUR login an administrator.
-- Create the user first: Authentication → Users → Add user (e-mail + password, auto-confirm).
-- Then replace the e-mail below, remove the two dashes, and run this line alone:
-- insert into public.admins (user_id, email) select id, email from auth.users where email = 'YOUR-EMAIL@example.com' on conflict (user_id) do nothing;
-- =====================================================================
