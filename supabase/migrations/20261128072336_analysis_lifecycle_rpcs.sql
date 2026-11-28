-- 분석 시도의 시작·성공·실패를 워커 전용 RPC 세 개로 정리한다.
--
-- 분석 이력의 기준은 analysis_attempts다. participants의 analysis_* 컬럼은 앱이
-- 단계 조회로 읽는 요약 사본이므로, 두 테이블을 항상 같은 트랜잭션에서 함께 갱신한다.
-- EXPERIMENT_PHASE_CHANGED·ANALYSIS_FAILED 이벤트는 analysis_attempts와 중복이므로
-- 기록하지 않는다(data-contract.md §3.4).
--
-- 워커 호출 순서: start_analysis → (분석) → complete_analysis 또는 fail_analysis
-- 시도 번호는 최초 0, 재시도 1·2이며 최초 포함 3회까지만 시도한다(architecture.md §5.1).

-- ============================================================================
-- start_analysis
--
-- 분석 가능한 참여자면 새 시도를 기록하고 ANALYZING으로 전환한 뒤 attempt_id를 반환한다.
--   MEASURING  : MEASUREMENT_UPLOAD_COMPLETED 사건이 있어야 시작
--   FAILED     : 누적 시도 3회 미만이면 재시도
--   ANALYZING  : 이전 실행이 비정상 종료한 경우. 열린 시도를 FAILED(ABORTED)로 마감하고
--                3회 미만이면 재시도
-- 재시도 한도에 도달하면 FAILED로 두고 NULL을 반환한다. 이 경우 워커는 분석하지 않는다.
-- ============================================================================
create function public.start_analysis(p_participant_id text)
returns uuid
language plpgsql
as $$
declare
  v_phase         public.experiment_phase;
  v_attempt_count integer;
  v_attempt_id    uuid;
begin
  select experiment_phase
    into v_phase
    from public.participants
   where participant_id = p_participant_id
     for update;

  if v_phase is null then
    raise exception 'participant not found: %', p_participant_id;
  end if;

  if v_phase = 'INTERVENING' then
    raise exception 'analysis already completed: %', p_participant_id;
  end if;

  if v_phase = 'MEASURING' and not exists (
    select 1
      from public.intervention_events
     where participant_id = p_participant_id
       and event_type = 'MEASUREMENT_UPLOAD_COMPLETED'
  ) then
    raise exception 'measurement upload not completed: %', p_participant_id;
  end if;

  if v_phase = 'ANALYZING' then
    update public.analysis_attempts
       set result = 'FAILED',
           finished_at = now(),
           error_code = 'ABORTED',
           error_summary = 'worker terminated before finishing the attempt'
     where participant_id = p_participant_id
       and result is null;
  end if;

  select count(*)
    into v_attempt_count
    from public.analysis_attempts
   where participant_id = p_participant_id;

  if v_attempt_count >= 3 then
    update public.participants
       set experiment_phase = 'FAILED',
           phase_updated_at = case when v_phase = 'FAILED' then phase_updated_at else now() end,
           analysis_last_error = coalesce(
             (select error_code
                from public.analysis_attempts
               where participant_id = p_participant_id
               order by started_at desc
               limit 1),
             analysis_last_error)
     where participant_id = p_participant_id;
    return null;
  end if;

  insert into public.analysis_attempts (participant_id, retry_number)
  values (p_participant_id, v_attempt_count)
  returning attempt_id into v_attempt_id;

  update public.participants
     set experiment_phase = 'ANALYZING',
         phase_updated_at = now(),
         analysis_retry_count = v_attempt_count,
         analysis_last_attempt_at = now()
   where participant_id = p_participant_id;

  return v_attempt_id;
end;
$$;

-- ============================================================================
-- complete_analysis
--
-- 시그니처는 그대로 두고 EXPERIMENT_PHASE_CHANGED 이벤트 기록만 제거한다.
-- ============================================================================
create or replace function public.complete_analysis(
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
end;
$$;

-- ============================================================================
-- fail_analysis
--
-- 군집화·저장 실패 또는 후보 0개일 때 호출한다. 시도를 FAILED로 마감하고
-- 참여자를 FAILED로 전환한다. 재시도 여부는 다음 start_analysis가 판단한다.
-- ============================================================================
create function public.fail_analysis(
  p_participant_id  text,
  p_attempt_id      uuid,
  p_error_code      text,
  p_error_summary   text,
  p_analysis_version text
)
returns void
language plpgsql
as $$
begin
  if not exists (
    select 1
      from public.participants
     where participant_id = p_participant_id
       and experiment_phase = 'ANALYZING'
  ) then
    raise exception 'participant is not in ANALYZING phase: %', p_participant_id;
  end if;

  update public.analysis_attempts
     set result = 'FAILED',
         finished_at = now(),
         error_code = p_error_code,
         error_summary = p_error_summary,
         analysis_version = p_analysis_version
   where attempt_id = p_attempt_id
     and participant_id = p_participant_id
     and result is null;

  if not found then
    raise exception 'open analysis attempt not found for participant: %', p_attempt_id;
  end if;

  update public.participants
     set experiment_phase = 'FAILED',
         phase_updated_at = now(),
         analysis_last_error = p_error_code
   where participant_id = p_participant_id;
end;
$$;

-- 새 함수에는 PUBLIC EXECUTE가 기본 부여되므로 워커 전용 권한으로 되돌린다.
revoke execute on function public.start_analysis(text) from public, anon, authenticated;
revoke execute on function public.fail_analysis(text, uuid, text, text, text) from public, anon, authenticated;
