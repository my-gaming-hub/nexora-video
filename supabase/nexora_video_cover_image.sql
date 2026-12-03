-- Add persistent channel cover art for Nexora Video creators.
-- Run in Supabase Dashboard -> SQL Editor. Safe to run more than once.
alter table public.nexora_video_profiles
  add column if not exists cover_url text;
