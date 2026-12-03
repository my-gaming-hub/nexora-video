-- In-app notifications for newly published videos from followed creators.
create table if not exists public.nexora_video_notifications (
  id uuid primary key default gen_random_uuid(),
  recipient_id uuid not null references auth.users(id) on delete cascade,
  creator_id uuid not null references auth.users(id) on delete cascade,
  post_id uuid not null references public.nexora_video_posts(id) on delete cascade,
  video_title text not null default 'New video',
  created_at timestamptz not null default now(),
  read_at timestamptz,
  unique (recipient_id, post_id)
);

create index if not exists nexora_video_notifications_recipient_idx
  on public.nexora_video_notifications (recipient_id, created_at desc);

alter table public.nexora_video_notifications enable row level security;

drop policy if exists "Users read own Nexora video notifications" on public.nexora_video_notifications;
create policy "Users read own Nexora video notifications"
  on public.nexora_video_notifications for select to authenticated
  using (auth.uid() = recipient_id);

drop policy if exists "Users update own Nexora video notifications" on public.nexora_video_notifications;
create policy "Users update own Nexora video notifications"
  on public.nexora_video_notifications for update to authenticated
  using (auth.uid() = recipient_id)
  with check (auth.uid() = recipient_id);

grant select, update on public.nexora_video_notifications to authenticated;

create or replace function public.nexora_video_notify_followers_on_publish()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
begin
  if new.status = 'published' and new.visibility = 'public' then
    insert into public.nexora_video_notifications
      (recipient_id, creator_id, post_id, video_title)
    select s.subscriber_id, new.user_id, new.id, coalesce(nullif(new.title, ''), 'New video')
    from public.nexora_video_subscriptions s
    where s.creator_id = new.user_id
      and s.subscriber_id <> new.user_id
    on conflict (recipient_id, post_id) do nothing;
  end if;
  return new;
end;
$$;

drop trigger if exists nexora_video_notify_followers_after_publish on public.nexora_video_posts;
create trigger nexora_video_notify_followers_after_publish
  after insert or update of status, visibility on public.nexora_video_posts
  for each row execute function public.nexora_video_notify_followers_on_publish();
