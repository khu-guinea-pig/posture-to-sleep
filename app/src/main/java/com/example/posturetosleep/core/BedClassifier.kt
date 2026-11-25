package com.example.posturetosleep.core

/** C가 모델 파일·전처리 규격을 제공하고 A가 Android 추론 연결을 구현한다. */
interface BedClassifier {
    /** 최근 10초의 1초 간격 원시 중력 벡터 10개를 시간순으로 받는다. */
    fun classify(samples: List<GravityVector>): BedState
}
