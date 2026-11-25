-- posture-to-sleep 초기 스키마 (v1)
--
-- 기준 문서:
--   docs/data-contract.md §3(저장 의미)
--   docs/interfaces.md §3(Android ↔ Supabase HTTP 계약)
--
-- 확정된 타입 규칙(data-contract.md §3):
--   participant_id        TEXT PK
--   sample_id / event_id  UUID PK (Android가 생성해 전송, 재전송 시 동일 값 유지)
--   occurred_at / received_at  TIMESTAMPTZ (received_at은 서버 최초 적재 시 now())
--   중력·조도              DOUBLE PRECISION
--   이벤트 payload         JSONB
--   schema_version         INTEGER (초기 1)
--   샘플·이벤트에 (participant_id, occurred_at) 인덱스
--
-- 개인정보 정책: 집 좌표·GPS 좌표·isAtHome은 어디에도 저장하지 않는다.
-- MVP는 사용자 인증이 없으므로 RLS를 적용하지 않는다(data-contract.md §7).

-- ============================================================================
-- enum types
-- ============================================================================

create type public.experiment_phase as enum (
  'MEASURING',
  'ANALYZING',
  'FAILED',
  'INTERVENING'
);

-- 수집은 측정(MEASURING)과 개입(INTERVENING) 기간에만 일어난다.
create type public.collection_phase as enum (
  'MEASURING',
  'INTERVENING'
);

-- ============================================================================
-- tables
-- ============================================================================

-- 참여자와 실험 상태
create table public.participants (
  participant_id           text primary key,
  target_bedtime           time not null,
  wake_time                time not null,
  measurement_started_at   timestamptz,
  experiment_phase         public.experiment_phase not null default 'MEASURING',
  phase_updated_at         timestamptz not null default now(),
  analysis_retry_count     integer not null default 0 check (analysis_retry_count between 0 and 2),
  analysis_last_error      text,
  analysis_last_attempt_at timestamptz,
  -- 미선택(NULL)이면 빈도·마지막 관측일 내림차순 첫 후보를 기본 목표 자세로 사용한다.
  selected_candidate_id    uuid
);

-- 분석된 자세 후보 (5일 측정 기간의 스마트폰 사용 자세를 군집화한 결과)
create table public.posture_candidates (
  candidate_id             uuid primary key default gen_random_uuid(),
  participant_id           text not null references public.participants (participant_id) on delete cascade,
  representative_gravity_x double precision not null,
  representative_gravity_y double precision not null,
  representative_gravity_z double precision not null,
  frequency                integer not null check (frequency >= 0),
  last_observed_on         date not null,
  analysis_version         text not null,
  created_at               timestamptz not null default now(),
  unique (participant_id, candidate_id)
);

-- 선택 후보가 반드시 같은 참여자의 후보여야 한다 (순환 참조라 별도 추가).
alter table public.participants
  add constraint participants_selected_candidate_id_fkey
  foreign key (participant_id, selected_candidate_id)
  references public.posture_candidates (participant_id, candidate_id)
  on delete set null (selected_candidate_id);

-- 자세 측정 샘플 (1초 간격, 중력 벡터는 기기 축 기준 원시 m/s², 정규화 없음)
create table public.sensor_samples (
  sample_id        uuid primary key,
  participant_id   text not null references public.participants (participant_id) on delete cascade,
  session_id       uuid,
  occurred_at      timestamptz not null,
  received_at      timestamptz not null default now(),
  gravity_x        double precision not null,
  gravity_y        double precision not null,
  gravity_z        double precision not null,
  illuminance_lux  double precision,
  collection_phase public.collection_phase not null,
  schema_version   integer not null default 1
);

-- 세션 및 개입 사건 (MVP는 별도 sessions 테이블 없이 session_id로 복원)
create table public.intervention_events (
  event_id       uuid primary key,
  participant_id text not null references public.participants (participant_id) on delete cascade,
  session_id     uuid,
  event_type     text not null,
  occurred_at    timestamptz not null,
  received_at    timestamptz not null default now(),
  payload        jsonb not null default '{}'::jsonb,
  schema_version integer not null default 1
);

-- 워커 분석 진단 이력 (분석 실패 원인·재시도 횟수 확인용)
create table public.analysis_attempts (
  attempt_id       uuid primary key default gen_random_uuid(),
  participant_id   text not null references public.participants (participant_id) on delete cascade,
  started_at       timestamptz not null default now(),
  finished_at      timestamptz,
  result           text check (result in ('SUCCESS', 'FAILED')),
  error_code       text,
  error_summary    text,
  retry_number     integer not null default 0 check (retry_number >= 0),
  analysis_version text
);

-- ============================================================================
-- indexes
-- ============================================================================

create index sensor_samples_participant_occurred_idx
  on public.sensor_samples (participant_id, occurred_at);

create index intervention_events_participant_occurred_idx
  on public.intervention_events (participant_id, occurred_at);

create index posture_candidates_participant_idx
  on public.posture_candidates (participant_id);

create index analysis_attempts_participant_idx
  on public.analysis_attempts (participant_id);

-- ============================================================================
-- RPC functions
--
-- 사용자 인증이 없는 MVP다. 앱의 participants 직접 UPDATE를 제한하고,
-- 필요한 갱신만 권한이 제한된 함수에서 수행한다.
-- participant_id만으로 호출자를 인증할 수는 없다(interfaces.md §1).
-- ============================================================================

-- 실험 시작 시 measurement_started_at을 최초 1회만 서버 시각으로 설정하고 반환한다.
-- 재호출해도 기존 값을 유지한다.
create or replace function public.start_measurement(p_participant_id text)
returns timestamptz
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_started_at timestamptz;
begin
  update public.participants
     set measurement_started_at = coalesce(measurement_started_at, now())
   where participant_id = p_participant_id
  returning measurement_started_at into v_started_at;

  if v_started_at is null then
    raise exception 'participant not found: %', p_participant_id;
  end if;

  return v_started_at;
end;
$$;

-- 참여자의 목표 자세 후보 선택을 저장한다.
-- 후보가 해당 참여자의 것인지 소유권을 검사하고, 성공 시 선택 값을 확정한다.
create or replace function public.select_posture_candidate(
  p_participant_id text,
  p_candidate_id   uuid
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
begin
  if not exists (
    select 1
      from public.posture_candidates
     where candidate_id = p_candidate_id
       and participant_id = p_participant_id
  ) then
    raise exception 'candidate not found or not owned by participant';
  end if;

  update public.participants
     set selected_candidate_id = p_candidate_id
   where participant_id = p_participant_id;

  return jsonb_build_object('selected_candidate_id', p_candidate_id);
end;
$$;

-- 워커 전용: 자세 후보 저장과 ANALYZING → INTERVENING 전환을 하나의 트랜잭션에서 수행한다.
--
-- p_candidates는 후보 배열이며 각 원소는 다음 키를 갖는다:
--   representative_gravity_x/y/z (double precision), frequency (integer),
--   last_observed_on ("YYYY-MM-DD")
--
-- 후보가 0개면 FAILED로 처리하는 책임은 워커에 있다. 이 함수는 후보가 1개 이상일 때만
-- 호출한다. Android(anon/authenticated)에는 실행 권한을 부여하지 않는다.
create or replace function public.complete_analysis(
  p_participant_id    text,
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
-- RPC 권한
--
-- 앱(anon/authenticated)이 호출하는 함수만 노출하고, 워커 전용 함수는
-- auto_expose 기본 권한을 되돌려 Android에서 호출하지 못하게 한다.
-- ============================================================================

-- 앱은 실험 단계·선택 후보·분석 상태를 직접 수정할 수 없다.
-- 취침·기상 시각 변경만 테이블 UPDATE로 허용한다.
revoke update on table public.participants from public, anon, authenticated;
grant update (target_bedtime, wake_time) on table public.participants to anon, authenticated;

-- 서버 데이터 삭제는 연구자가 수행하므로 앱 역할에는 삭제·초기화 권한을 주지 않는다.
revoke delete, truncate on table
  public.participants,
  public.posture_candidates,
  public.sensor_samples,
  public.intervention_events,
  public.analysis_attempts
from public, anon, authenticated;

-- SECURITY DEFINER 함수는 PUBLIC 기본 실행 권한을 회수한 뒤 앱 역할에만 허용한다.
revoke execute on function public.start_measurement(text) from public, anon, authenticated;
revoke execute on function public.select_posture_candidate(text, uuid) from public, anon, authenticated;
grant execute on function public.start_measurement(text) to anon, authenticated;
grant execute on function public.select_posture_candidate(text, uuid) to anon, authenticated;

-- PostgreSQL은 새 함수에 PUBLIC EXECUTE를 기본 부여하므로, 워커 전용 함수는
-- PUBLIC까지 되돌려야 Android(anon/authenticated)에서 호출되지 않는다.
revoke execute on function public.complete_analysis(text, text, jsonb) from public, anon, authenticated;
