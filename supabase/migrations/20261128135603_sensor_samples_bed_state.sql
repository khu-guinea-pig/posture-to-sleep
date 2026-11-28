-- 샘플마다 앱의 침대 판정 결과를 기록한다.
--
-- 분석 워커는 collection_phase = 'MEASURING'이고 bed_state = 'IN_BED'인 샘플만
-- 군집화한다. 값은 Android BedState(AppContract.kt)와 같다.
-- 실험 데이터가 없는 시점에 추가하므로 기본값 없이 NOT NULL로 두고,
-- schema_version은 1을 유지한다.

create type public.bed_state as enum (
  'IN_BED',
  'OUT_OF_BED',
  'UNKNOWN'
);

alter table public.sensor_samples
  add column bed_state public.bed_state not null;
