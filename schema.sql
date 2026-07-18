-- ════════════════════════════════════════════════════════════════
-- ALPHA-TRACKER — Schéma Supabase (PostgreSQL / PostgREST open-source)
-- @ By Brice Jct · Alpha OS · Groupe Alpha Nex Strasbourg
--
-- À exécuter dans : Supabase Dashboard → SQL Editor
-- Projet : uvjlrlbymzkogvsfrzdi
-- ════════════════════════════════════════════════════════════════

create table if not exists public.alpha_tracker_points (
  id           bigint generated always as identity primary key,
  device_id    text not null,
  lat          double precision not null check (lat  between  -90 and  90),
  lng          double precision not null check (lng  between -180 and 180),
  accuracy     double precision,
  speed        double precision,
  altitude     double precision,
  recorded_at  timestamptz not null,
  created_at   timestamptz not null default now()
);

-- Index principal : "dernier point d'un appareil" en O(log n)
create index if not exists idx_tracker_device_time
  on public.alpha_tracker_points (device_id, recorded_at desc);

-- ════════════════════════════════════════════════════════════════
-- RLS (Row Level Security)
-- MVP DE TEST : insert + select ouverts au rôle anon.
-- ⚠ AVANT PROD : voir la section "Durcissement" du README
--   (la clé publishable étant publique, n'importe qui connaissant
--    l'URL pourrait insérer/lire — acceptable pour un test, pas plus).
-- ════════════════════════════════════════════════════════════════

alter table public.alpha_tracker_points enable row level security;

drop policy if exists "tracker_insert_anon" on public.alpha_tracker_points;
create policy "tracker_insert_anon"
  on public.alpha_tracker_points
  for insert
  to anon
  with check (true);

drop policy if exists "tracker_select_anon" on public.alpha_tracker_points;
create policy "tracker_select_anon"
  on public.alpha_tracker_points
  for select
  to anon
  using (true);

-- ════════════════════════════════════════════════════════════════
-- Rétention (optionnel) : purge des points > 30 jours
-- À planifier via l'extension pg_cron (Dashboard → Database → Extensions)
-- ════════════════════════════════════════════════════════════════
-- select cron.schedule(
--   'purge_alpha_tracker',
--   '0 3 * * *',
--   $$ delete from public.alpha_tracker_points
--      where created_at < now() - interval '30 days' $$
-- );
