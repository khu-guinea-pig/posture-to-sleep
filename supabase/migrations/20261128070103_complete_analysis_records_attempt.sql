-- complete_analysis가 분석 성공 기록까지 같은 트랜잭션에서 남기도록 확장한다.
--
-- 기존 함수는 후보 저장과 INTERVENING 전환만 했다. 워커가 시도 마감과 단계 변경 이벤트를
-- 따로 호출하면, 그 사이 중단 시 단계는 INTERVENING인데 시도 이력은 미완료로 남는다.
-- 이제 네 작업(후보 저장, 단계 전환, 시도 마감, EXPERIMENT_PHASE_CHANGED 기록)을
-- 한 번에 커밋하거나 한 번에 취소한다.
--
-- p_attempt_id: 워커가 분석 시작 전에 analysis_attempts에 기록한 시도 ID.
-- 해당 참여자의 것이고 아직 마감되지 않은 시도여야 한다.

drop function public.complete_analysis(text, text, jsonb);

create function public.complete_analysis(
  p_participant_id    text,
  p_attempt_id        uuid,
  p_analysis_version  text,
  p_candidates        jsonb
)
returns void
language plpgsql
as $$
declare
  v_candidate jsonb;
begin
  if jsonb_typeof(p_candidates) <> 'array' or jsonb_array_length(p_candidates) = 0 then
    raise exception 'p_candidates must be a non-empty array';
  end if;

  if not exists (
    select 1
      from public.participants
     where participant_id = p_participant_id
       and experiment_phase = 'ANALYZING'
  ) then
    raise exception 'participant is not in ANALYZING phase: %', p_participant_id;
  end if;

  update public.analysis_attempts
     set result = 'SUCCESS',
         finished_at = now(),
         analysis_version = p_analysis_version
   where attempt_id = p_attempt_id
     and participant_id = p_participant_id
     and result is null;

  if not found then
    raise exception 'open analysis attempt not found for participant: %', p_attempt_id;
  end if;

  for v_candidate in select * from jsonb_array_elements(p_candidates) loop
    insert into public.posture_candidates (
      candidate_id,
      participant_id,
      representative_gravity_x,
      representative_gravity_y,
      representative_gravity_z,
      frequency,
      last_observed_on,
      analysis_version,
      created_at
    ) values (
      gen_random_uuid(),
      p_participant_id,
      (v_candidate ->> 'representative_gravity_x')::double precision,
      (v_candidate ->> 'representative_gravity_y')::double precision,
      (v_candidate ->> 'representative_gravity_z')::double precision,
      (v_candidate ->> 'frequency')::integer,
      (v_candidate ->> 'last_observed_on')::date,
      p_analysis_version,
      now()
    );
  end loop;

  update public.participants
     set experiment_phase = 'INTERVENING',
         phase_updated_at = now(),
         analysis_retry_count = 0,
         analysis_last_error = null
   where participant_id = p_participant_id;

  insert into public.intervention_events (
    event_id,
    participant_id,
    session_id,
    event_type,
    occurred_at,
    payload
  ) values (
    gen_random_uuid(),
    p_participant_id,
    null,
    'EXPERIMENT_PHASE_CHANGED',
    now(),
    jsonb_build_object('from_phase', 'ANALYZING', 'to_phase', 'INTERVENING')
  );
end;
$$;

-- 새 함수에도 PUBLIC EXECUTE가 기본 부여되므로 워커 전용 권한을 다시 회수한다.
revoke execute on function public.complete_analysis(text, uuid, text, jsonb) from public, anon, authenticated;
