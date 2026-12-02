-- 수면 일정 변경 이력
--
-- participants에는 현재 취침·기상 시각만 남아서, 일정을 바꾸면 워커가 과거 밤까지 새 일정으로
-- 나눴다. 등록과 일정 변경마다 한 행을 남겨 워커가 샘플 시각에 유효했던 일정을 쓰게 한다.
--
-- effective_from은 서버가 변경을 받은 시각이다. 앱은 일정을 저장하면 바로 동기화하므로 보통
-- 변경 시각과 거의 같고, 오프라인이면 연결된 뒤의 시각이 된다.
-- 앱은 동기화할 때마다 같은 값으로 PATCH하므로, 값이 실제로 바뀐 경우에만 기록한다.

create table public.participant_schedule_history (
  participant_id  text not null references public.participants (participant_id) on delete cascade,
  effective_from  timestamptz not null default now(),
  target_bedtime  time not null,
  wake_time       time not null
);

create index participant_schedule_history_participant_idx
  on public.participant_schedule_history (participant_id, effective_from);

create or replace function public.record_schedule_change()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  insert into public.participant_schedule_history (participant_id, target_bedtime, wake_time)
  values (new.participant_id, new.target_bedtime, new.wake_time);
  return null;
end;
$$;

create trigger participants_schedule_inserted
  after insert on public.participants
  for each row execute function public.record_schedule_change();

create trigger participants_schedule_updated
  after update of target_bedtime, wake_time on public.participants
  for each row
  when (old.target_bedtime is distinct from new.target_bedtime
        or old.wake_time is distinct from new.wake_time)
  execute function public.record_schedule_change();

-- 이미 등록된 참여자는 지금 일정을 첫 이력으로 둔다. 그 전 변경은 알 수 없고, 워커는 첫 이력을
-- 그 이전 샘플에도 쓰므로 지금까지는 이 일정 하나로 나눈다(이 마이그레이션 전과 같은 결과).
insert into public.participant_schedule_history (participant_id, target_bedtime, wake_time)
select participant_id, target_bedtime, wake_time
  from public.participants;

-- 워커만 읽는다. 앱 역할에는 열지 않는다.
revoke all on table public.participant_schedule_history from public, anon, authenticated;
revoke execute on function public.record_schedule_change() from public, anon, authenticated;
