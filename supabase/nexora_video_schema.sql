-- Nexora Video backend foundation
-- Run once in Supabase Dashboard -> SQL Editor.
-- Uses the existing Supabase Auth project; all app data is isolated in Nexora Video tables
-- and the dedicated nexora-video storage bucket.

create extension if not exists pgcrypto;

create table if not exists public.nexora_video_profiles (
  id uuid primary key references auth.users(id) on delete cascade,
  username text not null unique,
  display_name text not null default 'Nexora Creator',
  bio text not null default '',
  avatar_url text,
  cover_url text,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  is_verified boolean not null default false
);

-- Keep existing installations compatible with the official creator badge field.
alter table public.nexora_video_profiles
  add column if not exists is_verified boolean not null default false;
alter table public.nexora_video_profiles
  add column if not exists cover_url text;

create table if not exists public.nexora_video_posts (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  title text not null,
  description text not null default '',
  video_url text not null,
  thumbnail_url text,
  video_type text not null default 'video',
  visibility text not null default 'public' check (visibility in ('public','unlisted','private')),
  status text not null default 'published' check (status in ('processing','published','removed')),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create index if not exists nexora_video_posts_feed_idx
  on public.nexora_video_posts (status, visibility, created_at desc);
create index if not exists nexora_video_posts_user_idx
  on public.nexora_video_posts (user_id, created_at desc);

create table if not exists public.nexora_video_likes (
  id uuid primary key default gen_random_uuid(),
  post_id uuid not null references public.nexora_video_posts(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  created_at timestamptz not null default now(),
  unique (post_id, user_id)
);
create index if not exists nexora_video_likes_post_idx
  on public.nexora_video_likes (post_id);

create table if not exists public.nexora_video_comments (
  id uuid primary key default gen_random_uuid(),
  post_id uuid not null references public.nexora_video_posts(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  body text not null check (char_length(body) between 1 and 2000),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create index if not exists nexora_video_comments_post_idx
  on public.nexora_video_comments (post_id, created_at asc);

create table if not exists public.nexora_video_subscriptions (
  id uuid primary key default gen_random_uuid(),
  subscriber_id uuid not null references auth.users(id) on delete cascade,
  creator_id uuid not null references auth.users(id) on delete cascade,
  created_at timestamptz not null default now(),
  check (subscriber_id <> creator_id),
  unique (subscriber_id, creator_id)
);
create index if not exists nexora_video_subscriptions_creator_idx
  on public.nexora_video_subscriptions (creator_id);

-- Automatically create a Nexora Video profile for every new shared Auth account.
create or replace function public.nexora_video_handle_new_user()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
  base_name text;
begin
  base_name := lower(regexp_replace(split_part(coalesce(new.email, 'creator'), '@', 1), '[^a-zA-Z0-9_]+', '_', 'g'));
  insert into public.nexora_video_profiles (id, username, display_name)
  values (
    new.id,
    coalesce(nullif(base_name, ''), 'creator') || '_' || left(new.id::text, 6),
    coalesce(nullif(split_part(coalesce(new.email, ''), '@', 1), ''), 'Nexora Creator')
  )
  on conflict (id) do nothing;
  return new;
end;
$$;

drop trigger if exists nexora_video_on_auth_user_created on auth.users;
create trigger nexora_video_on_auth_user_created
  after insert on auth.users
  for each row execute procedure public.nexora_video_handle_new_user();

-- Backfill profiles for existing Nexora Chat / shared Auth users.
insert into public.nexora_video_profiles (id, username, display_name)
select
  u.id,
  coalesce(nullif(lower(regexp_replace(split_part(coalesce(u.email, 'creator'), '@', 1), '[^a-zA-Z0-9_]+', '_', 'g')), ''), 'creator')
    || '_' || left(u.id::text, 6),
  coalesce(nullif(split_part(coalesce(u.email, ''), '@', 1), ''), 'Nexora Creator')
from auth.users u
on conflict (id) do nothing;

alter table public.nexora_video_profiles enable row level security;
alter table public.nexora_video_posts enable row level security;
alter table public.nexora_video_likes enable row level security;
alter table public.nexora_video_comments enable row level security;
alter table public.nexora_video_subscriptions enable row level security;

-- Profiles: public creator identity; users may edit only their own profile.
drop policy if exists "Nexora video profiles are viewable" on public.nexora_video_profiles;
create policy "Nexora video profiles are viewable"
  on public.nexora_video_profiles for select using (true);
drop policy if exists "Users insert own Nexora video profile" on public.nexora_video_profiles;
create policy "Users insert own Nexora video profile"
  on public.nexora_video_profiles for insert to authenticated with check (auth.uid() = id);
drop policy if exists "Users update own Nexora video profile" on public.nexora_video_profiles;
create policy "Users update own Nexora video profile"
  on public.nexora_video_profiles for update to authenticated
  using (auth.uid() = id) with check (auth.uid() = id);

-- Feed: anyone can read published public videos; owners manage their own posts.
drop policy if exists "Public can read published Nexora videos" on public.nexora_video_posts;
create policy "Public can read published Nexora videos"
  on public.nexora_video_posts for select
  using (status = 'published' and visibility = 'public' or auth.uid() = user_id);
drop policy if exists "Creators can publish Nexora videos" on public.nexora_video_posts;
create policy "Creators can publish Nexora videos"
  on public.nexora_video_posts for insert to authenticated with check (auth.uid() = user_id);
drop policy if exists "Creators can update own Nexora videos" on public.nexora_video_posts;
create policy "Creators can update own Nexora videos"
  on public.nexora_video_posts for update to authenticated
  using (auth.uid() = user_id) with check (auth.uid() = user_id);
drop policy if exists "Creators can delete own Nexora videos" on public.nexora_video_posts;
create policy "Creators can delete own Nexora videos"
  on public.nexora_video_posts for delete to authenticated using (auth.uid() = user_id);

-- Likes: public counts/identities, but each signed-in user controls only their own likes.
drop policy if exists "Nexora video likes are viewable" on public.nexora_video_likes;
create policy "Nexora video likes are viewable"
  on public.nexora_video_likes for select using (true);
drop policy if exists "Users add own Nexora video likes" on public.nexora_video_likes;
create policy "Users add own Nexora video likes"
  on public.nexora_video_likes for insert to authenticated with check (auth.uid() = user_id);
drop policy if exists "Users remove own Nexora video likes" on public.nexora_video_likes;
create policy "Users remove own Nexora video likes"
  on public.nexora_video_likes for delete to authenticated using (auth.uid() = user_id);

-- Comments: public read; authors may add, edit, and delete only their own comments.
drop policy if exists "Nexora video comments are viewable" on public.nexora_video_comments;
create policy "Nexora video comments are viewable"
  on public.nexora_video_comments for select using (true);
drop policy if exists "Users add own Nexora video comments" on public.nexora_video_comments;
create policy "Users add own Nexora video comments"
  on public.nexora_video_comments for insert to authenticated with check (auth.uid() = user_id);
drop policy if exists "Users update own Nexora video comments" on public.nexora_video_comments;
create policy "Users update own Nexora video comments"
  on public.nexora_video_comments for update to authenticated
  using (auth.uid() = user_id) with check (auth.uid() = user_id);
drop policy if exists "Users delete own Nexora video comments" on public.nexora_video_comments;
create policy "Users delete own Nexora video comments"
  on public.nexora_video_comments for delete to authenticated using (auth.uid() = user_id);

-- Subscriptions: visible publicly; a user can manage only their own subscriptions.
drop policy if exists "Nexora subscriptions are viewable" on public.nexora_video_subscriptions;
create policy "Nexora subscriptions are viewable"
  on public.nexora_video_subscriptions for select using (true);
drop policy if exists "Users follow creators" on public.nexora_video_subscriptions;
create policy "Users follow creators"
  on public.nexora_video_subscriptions for insert to authenticated
  with check (auth.uid() = subscriber_id);
drop policy if exists "Users unfollow creators" on public.nexora_video_subscriptions;
create policy "Users unfollow creators"
  on public.nexora_video_subscriptions for delete to authenticated
  using (auth.uid() = subscriber_id);

-- Dedicated public-read bucket for Nexora Video media; uploads remain authenticated and user-scoped.
insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values (
  'nexora-video',
  'nexora-video',
  true,
  52428800,
  array['video/mp4','video/webm','video/quicktime','image/jpeg','image/png','image/webp']
)
on conflict (id) do update set
  public = excluded.public,
  file_size_limit = excluded.file_size_limit,
  allowed_mime_types = excluded.allowed_mime_types;

drop policy if exists "Public can read Nexora Video media" on storage.objects;
create policy "Public can read Nexora Video media"
  on storage.objects for select using (bucket_id = 'nexora-video');
drop policy if exists "Users upload to own Nexora Video folder" on storage.objects;
create policy "Users upload to own Nexora Video folder"
  on storage.objects for insert to authenticated
  with check (bucket_id = 'nexora-video' and (storage.foldername(name))[1] = auth.uid()::text);
drop policy if exists "Users update own Nexora Video media" on storage.objects;
create policy "Users update own Nexora Video media"
  on storage.objects for update to authenticated
  using (bucket_id = 'nexora-video' and (storage.foldername(name))[1] = auth.uid()::text)
  with check (bucket_id = 'nexora-video' and (storage.foldername(name))[1] = auth.uid()::text);
drop policy if exists "Users delete own Nexora Video media" on storage.objects;
create policy "Users delete own Nexora Video media"
  on storage.objects for delete to authenticated
  using (bucket_id = 'nexora-video' and (storage.foldername(name))[1] = auth.uid()::text);
