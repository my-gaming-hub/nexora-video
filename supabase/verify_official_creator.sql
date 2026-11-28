-- Verify the official Nexora Video creator account.
-- Run this once in Supabase Dashboard -> SQL Editor.
alter table public.nexora_video_profiles
  add column if not exists is_verified boolean not null default false;

update public.nexora_video_profiles
set is_verified = true, updated_at = now()
where id = '58533442-9e47-4edc-9568-4c909da93b49'::uuid;
