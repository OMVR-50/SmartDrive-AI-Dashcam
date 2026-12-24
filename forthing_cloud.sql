-- Forthing Dash-Cam V8 cloud (Supabase). Paste everything into Supabase -> SQL Editor -> Run.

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

create or replace function public.is_admin() returns boolean
language sql stable security definer set search_path = public as $$
  select exists (select 1 from public.admins where user_id = auth.uid());
$$;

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

drop policy if exists "admins manage licences" on public.licenses;
create policy "admins manage licences" on public.licenses for all using (public.is_admin()) with check (public.is_admin());

drop policy if exists "admins read log" on public.admin_log;
create policy "admins read log" on public.admin_log for select using (public.is_admin());
drop policy if exists "admins write log" on public.admin_log;
create policy "admins write log" on public.admin_log for insert with check (public.is_admin());

drop policy if exists "read reports" on public.road_reports;
create policy "read reports" on public.road_reports for select using (true);
drop policy if exists "insert reports" on public.road_reports;
create policy "insert reports" on public.road_reports for insert with check (
  lat between 21 and 32.5 and lon between 24 and 37.5
);

-- phones register themselves and receive ONLY their own licence tier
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
grant execute on function public.ping_device(text, text, text) to anon, authenticated;

-- first live configuration (everything Free, red accent)
insert into public.config_versions (config, note, admin_email)
select '{"features":{"selfie_camera":"free","dual_camera":"free","dvr_live":"free","dvr_sd":"free","radar_alerts":"free","live_reports":"free","mobile_reports":"free","parking":"free","voice":"free","themes":"premium"},"accent":"red","announcement":"","announcement_level":"info","min_version_code":0,"update_url":""}'::jsonb,
       'Initial configuration', 'setup'
where not exists (select 1 from public.config_versions);

-- AFTER creating your admin user (Authentication -> Users -> Add user), run this with YOUR e-mail:
-- insert into public.admins (user_id, email) select id, email from auth.users where email = 'YOUR-EMAIL@example.com';
