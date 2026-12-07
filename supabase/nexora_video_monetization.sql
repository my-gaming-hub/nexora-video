-- Nexora Video monetization foundation
-- Run in Supabase SQL Editor AFTER nexora_video_schema.sql and nexora_video_channel_features.sql.
-- This migration stores analytics and verified subscription state. It does NOT invent ad revenue:
-- AdMob/AdSense remain the source of truth for payable earnings.

create table if not exists public.nexora_video_monetization_admins (
  user_id uuid primary key references auth.users(id) on delete cascade,
  created_at timestamptz not null default now()
);
alter table public.nexora_video_monetization_admins enable row level security;

create or replace function public.nexora_video_is_monetization_admin()
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
  select exists (
    select 1 from public.nexora_video_monetization_admins a
    where a.user_id = auth.uid()
  );
$$;

drop policy if exists "Admins can read their own admin grant" on public.nexora_video_monetization_admins;
create policy "Admins can read their own admin grant"
  on public.nexora_video_monetization_admins for select to authenticated
  using (user_id = auth.uid());


-- Allow the explicitly allow-listed monetization admin to inspect aggregate view analytics.
drop policy if exists "Monetization admins can inspect all video views" on public.nexora_video_views;
create policy "Monetization admins can inspect all video views"
  on public.nexora_video_views for select to authenticated
  using (public.nexora_video_is_monetization_admin());

create table if not exists public.nexora_video_ad_events (
  id uuid primary key default gen_random_uuid(),
  user_id uuid references auth.users(id) on delete set null,
  platform text not null check (platform in ('android','web')),
  placement text not null check (placement in ('feed_banner','video_preroll','video_midroll','rewarded')),
  event_type text not null check (event_type in ('placement_loaded','ad_loaded','ad_impression','ad_clicked','reward_earned','ad_failed')),
  ad_network text not null check (ad_network in ('admob','adsense','other','test')),
  post_id uuid references public.nexora_video_posts(id) on delete set null,
  created_at timestamptz not null default now()
);
create index if not exists nexora_video_ad_events_created_idx
  on public.nexora_video_ad_events (created_at desc);
create index if not exists nexora_video_ad_events_platform_idx
  on public.nexora_video_ad_events (platform, placement, created_at desc);
alter table public.nexora_video_ad_events enable row level security;

drop policy if exists "Signed in users can record own ad events" on public.nexora_video_ad_events;
create policy "Signed in users can record own ad events"
  on public.nexora_video_ad_events for insert to authenticated
  with check (user_id is null or user_id = auth.uid());
drop policy if exists "Monetization admins can inspect ad events" on public.nexora_video_ad_events;
create policy "Monetization admins can inspect ad events"
  on public.nexora_video_ad_events for select to authenticated
  using (public.nexora_video_is_monetization_admin());

create table if not exists public.nexora_video_premium_subscriptions (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  provider text not null check (provider in ('stripe','paystack','other')),
  provider_customer_id text,
  provider_subscription_id text unique,
  plan_code text not null default 'premium_monthly',
  status text not null check (status in ('pending','active','past_due','cancelled','expired','refunded')),
  current_period_start timestamptz,
  current_period_end timestamptz,
  cancel_at_period_end boolean not null default false,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create index if not exists nexora_video_premium_user_idx
  on public.nexora_video_premium_subscriptions (user_id, status, current_period_end desc);
alter table public.nexora_video_premium_subscriptions enable row level security;

drop policy if exists "Users can read their own premium status" on public.nexora_video_premium_subscriptions;
create policy "Users can read their own premium status"
  on public.nexora_video_premium_subscriptions for select to authenticated
  using (user_id = auth.uid());
drop policy if exists "Monetization admins can inspect premium subscriptions" on public.nexora_video_premium_subscriptions;
create policy "Monetization admins can inspect premium subscriptions"
  on public.nexora_video_premium_subscriptions for select to authenticated
  using (public.nexora_video_is_monetization_admin());

-- No INSERT/UPDATE/DELETE policy is granted to clients for premium records.
-- A trusted payment webhook using the Supabase service-role key must maintain this table.
grant select on public.nexora_video_premium_subscriptions to authenticated;
grant select, insert on public.nexora_video_ad_events to authenticated;
grant select on public.nexora_video_monetization_admins to authenticated;

create or replace view public.nexora_video_owner_analytics
with (security_invoker = true)
as
select
  (select count(*) from public.nexora_video_posts p
   where p.status = 'published' and p.visibility = 'public') as published_videos,
  (select count(*) from public.nexora_video_views v
   where v.viewed_at >= now() - interval '30 days') as video_views_30d,
  (select count(*) from public.nexora_video_ad_events e
   where e.event_type = 'ad_impression'
     and e.created_at >= now() - interval '30 days') as recorded_ad_impressions_30d,
  (select count(*) from public.nexora_video_premium_subscriptions s
   where s.status = 'active'
     and (s.current_period_end is null or s.current_period_end > now())) as active_premium_subscriptions;
grant select on public.nexora_video_owner_analytics to authenticated;

-- Owner/admin grant: replace the UUID below with the owner's Supabase Auth user UUID,
-- then execute this statement manually in SQL Editor. Never expose a service-role key in the app.
-- insert into public.nexora_video_monetization_admins (user_id)
-- values ('YOUR-AUTH-USER-UUID')
-- on conflict (user_id) do nothing;
