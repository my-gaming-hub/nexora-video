-- Nexora Video channel features: community posts and video view analytics
-- Run once in Supabase Dashboard -> SQL Editor after nexora_video_schema.sql.

create table if not exists public.nexora_video_community_posts (
  id uuid primary key default gen_random_uuid(),
  creator_id uuid not null references auth.users(id) on delete cascade,
  body text not null check (char_length(body) between 1 and 5000),
  image_url text,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create index if not exists nexora_video_community_posts_creator_idx
  on public.nexora_video_community_posts (creator_id, created_at desc);

create table if not exists public.nexora_video_views (
  id uuid primary key default gen_random_uuid(),
  post_id uuid not null references public.nexora_video_posts(id) on delete cascade,
  viewer_id uuid references auth.users(id) on delete set null,
  viewed_at timestamptz not null default now()
);
create index if not exists nexora_video_views_post_idx
  on public.nexora_video_views (post_id, viewed_at desc);

alter table public.nexora_video_community_posts enable row level security;
alter table public.nexora_video_views enable row level security;

drop policy if exists "Public can read Nexora community posts" on public.nexora_video_community_posts;
create policy "Public can read Nexora community posts"
  on public.nexora_video_community_posts for select using (true);
drop policy if exists "Creators can publish own community posts" on public.nexora_video_community_posts;
create policy "Creators can publish own community posts"
  on public.nexora_video_community_posts for insert to authenticated
  with check (auth.uid() = creator_id);
drop policy if exists "Creators can update own community posts" on public.nexora_video_community_posts;
create policy "Creators can update own community posts"
  on public.nexora_video_community_posts for update to authenticated
  using (auth.uid() = creator_id) with check (auth.uid() = creator_id);
drop policy if exists "Creators can delete own community posts" on public.nexora_video_community_posts;
create policy "Creators can delete own community posts"
  on public.nexora_video_community_posts for delete to authenticated
  using (auth.uid() = creator_id);

-- Anyone can register a view; the app only records after a video starts.
drop policy if exists "Views can be recorded" on public.nexora_video_views;
create policy "Views can be recorded"
  on public.nexora_video_views for insert
  with check (viewer_id is null or viewer_id = auth.uid());
-- Only the creator of the viewed video can inspect its view records.
drop policy if exists "Creators can inspect views on own videos" on public.nexora_video_views;
create policy "Creators can inspect views on own videos"
  on public.nexora_video_views for select to authenticated
  using (exists (
    select 1 from public.nexora_video_posts p
    where p.id = post_id and p.user_id = auth.uid()
  ));
