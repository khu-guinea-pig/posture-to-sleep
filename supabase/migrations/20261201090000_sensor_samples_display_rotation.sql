-- 샘플마다 화면 회전을 기록하고, 중력 벡터를 화면 내용 축으로 저장한다.
--
-- display_rotation은 Android Surface.ROTATION_* 값(0~3)이다. 값이 있으면 gravity_x/y/z는
-- 그 회전으로 돌린 화면 내용 축(내용 오른쪽 +x, 위쪽 +y, 화면 밖 +z) m/s²이고, NULL이면
-- 이전처럼 기기 축 원시 값이다(이 컬럼 이전에 쌓인 샘플, 회전을 읽지 못한 샘플).
-- 회전은 z축 기준 90° 단위라 z와 크기는 같고, 회전 값으로 기기 축 값을 되돌릴 수 있다.
-- 이미 쌓인 데이터가 있으므로 NULL을 허용하고, schema_version은 1을 유지한다.

alter table public.sensor_samples
  add column display_rotation smallint
    check (display_rotation between 0 and 3);

comment on column public.sensor_samples.display_rotation is
  'Android Surface.ROTATION_* (0~3). NULL이면 gravity_x/y/z는 기기 축 원시 값, 아니면 화면 내용 축 값';
