-- JIKZO Video Creator Partner Program
-- Run AFTER nexora_video_schema.sql, nexora_video_channel_features.sql,
-- and nexora_video_monetization.sql.
--
-- Eligibility:
-- Route A: >= 1,000 subscribers.
-- Route B: >= 500 subscribers AND >= 1,000,000 total views OR
--          >= 1,000,000 distinct signed-in viewers.
-- Both routes: applause on >= 10 distinct videos in the rolling last 30 days.

create table if not exists public.nexora_video_applause (
  id uuid primary key default gen_random_uuid(),
  post_id uuid not null references public.nexora_video_posts(id) on delete cascade,
  creator_id uuid not null references auth.users(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  created_at timestamptz not null default now(),
  constraint nexora_video_applause_not_self check (creator_id <> user_id),
  constraint nexora_video_applause_once_per_video unique (post_id, user_id)
);
create index if not exists nexora_video_applause_creator_date_idx
  on public.nexora_video_applause (creator_id, created_at desc);
create index if not exists nexora_video_applause_post_idx
  on public.nexora_video_applause (post_id);
alter table public.nexora_video_applause enable row level security;

drop policy if exists "Applause is publicly readable" on public.nexora_video_applause;
create policy "Applause is publicly readable"
  on public.nexora_video_applause for select using (true);

drop policy if exists "Signed-in viewers can applaud another creator's video" on public.nexora_video_applause;
create policy "Signed-in viewers can applaud another creator's video"
  on public.nexora_video_applause for insert to authenticated
  with check (
    user_id = auth.uid()
    and creator_id <> auth.uid()
    and exists (
      select 1 from public.nexora_video_posts p
      where p.id = post_id
        and p.user_id = creator_id
        and p.status = 'published'
        and p.visibility = 'public'
    )
  );

grant select, insert on public.nexora_video_applause to authenticated;

-- A creator can read their own eligibility metrics only. Views with a null
-- viewer_id count toward total views, but not unique viewers.
create or replace function public.nexora_video_my_creator_eligibility()
returns table (
  subscriber_count bigint,
  total_views bigint,
  unique_viewers bigint,
  applauded_videos_30d bigint,
  route_a_qualified boolean,
  route_b_qualified boolean,
  eligible boolean,
  qualification_route text
)
language sql
stable
security definer
set search_path = ''
as $$
  with me as (
    select auth.uid() as creator_id
  ),
  counts as (
    select
      (select count(*) from public.nexora_video_subscriptions s
       where s.creator_id = me.creator_id) as subscribers,
      (select count(*) from public.nexora_video_views v
       join public.nexora_video_posts p on p.id = v.post_id
       where p.user_id = me.creator_id
         and p.status = 'published' and p.visibility = 'public') as views,
      (select count(distinct v.viewer_id) from public.nexora_video_views v
       join public.nexora_video_posts p on p.id = v.post_id
       where p.user_id = me.creator_id
         and p.status = 'published' and p.visibility = 'public'
         and v.viewer_id is not null) as unique_people,
      (select count(distinct a.post_id) from public.nexora_video_applause a
       where a.creator_id = me.creator_id
         and a.created_at >= now() - interval '30 days') as applauded
    from me
  )
  select
    subscribers,
    views,
    unique_people,
    applauded,
    subscribers >= 1000,
    subscribers >= 500 and (views >= 1000000 or unique_people >= 1000000),
    (subscribers >= 1000 or
      (subscribers >= 500 and (views >= 1000000 or unique_people >= 1000000)))
      and applauded >= 10,
    case
      when subscribers >= 1000 then 'route_a_1000_subscribers'
      when subscribers >= 500 and (views >= 1000000 or unique_people >= 1000000)
        then 'route_b_500_subscribers_plus_1m_views_or_unique_viewers'
      else null
    end
  from counts
  where (select creator_id from me) is not null;
$$;
grant execute on function public.nexora_video_my_creator_eligibility() to authenticated;

create table if not exists public.nexora_video_creator_monetization_applications (
  id uuid primary key default gen_random_uuid(),
  creator_id uuid not null unique references auth.users(id) on delete cascade,
  status text not null default 'pending'
    check (status in ('pending','approved','rejected','suspended')),
  qualification_route text not null,
  submitted_at timestamptz not null default now(),
  reviewed_at timestamptz,
  reviewed_by uuid references auth.users(id) on delete set null,
  admin_note text
);
alter table public.nexora_video_creator_monetization_applications enable row level security;

drop policy if exists "Creators can read own monetization application" on public.nexora_video_creator_monetization_applications;
create policy "Creators can read own monetization application"
  on public.nexora_video_creator_monetization_applications for select to authenticated
  using (creator_id = auth.uid());

drop policy if exists "Monetization admins can review creator applications" on public.nexora_video_creator_monetization_applications;
create policy "Monetization admins can review creator applications"
  on public.nexora_video_creator_monetization_applications for all to authenticated
  using (public.nexora_video_is_monetization_admin())
  with check (public.nexora_video_is_monetization_admin());

grant select on public.nexora_video_creator_monetization_applications to authenticated;

create or replace function public.nexora_video_apply_for_creator_monetization()
returns uuid
language plpgsql
security definer
set search_path = ''
as $$
declare
  eligibility record;
  application_id uuid;
begin
  if auth.uid() is null then
    raise exception 'Sign in before applying.';
  end if;

  select * into eligibility
  from public.nexora_video_my_creator_eligibility();

  if not coalesce(eligibility.eligible, false) then
    raise exception 'You have not met the JIKZO Creator Partner requirements yet.';
  end if;

  insert into public.nexora_video_creator_monetization_applications
    (creator_id, qualification_route)
  values (auth.uid(), eligibility.qualification_route)
  on conflict (creator_id) do update
    set qualification_route = excluded.qualification_route,
        status = case
          when public.nexora_video_creator_monetization_applications.status = 'rejected'
            then 'pending'
          else public.nexora_video_creator_monetization_applications.status
        end,
        submitted_at = case
          when public.nexora_video_creator_monetization_applications.status = 'rejected'
            then now()
          else public.nexora_video_creator_monetization_applications.submitted_at
        end
  returning id into application_id;

  return application_id;
end;
$$;
grant execute on function public.nexora_video_apply_for_creator_monetization() to authenticated;

-- Only allow-listed monetization admins can make review decisions.
create or replace function public.nexora_video_review_creator_application(
  p_application_id uuid,
  p_decision text,
  p_admin_note text default null
)
returns void
language plpgsql
security definer
set search_path = ''
as $$
begin
  if not public.nexora_video_is_monetization_admin() then
    raise exception 'Only a JIKZO monetization admin can review applications.';
  end if;
  if p_decision not in ('approved', 'rejected', 'suspended') then
    raise exception 'Invalid creator application decision.';
  end if;
  update public.nexora_video_creator_monetization_applications
  set status = p_decision,
      reviewed_at = now(),
      reviewed_by = auth.uid(),
      admin_note = nullif(trim(p_admin_note), '')
  where id = p_application_id;
  if not found then
    raise exception 'Creator application not found.';
  end if;
end;
$$;
grant execute on function public.nexora_video_review_creator_application(uuid, text, text) to authenticated;
