package com.example.posturetosleep.ui.guide

import android.content.res.AssetManager

/**
 * 안내 캐릭터 3종. 계산·렌더링은 같고 모델 파일만 다르다.
 * 최종 캐릭터를 정하면 나머지 항목과 그 GLB 파일만 지우면 된다.
 *
 * 최종 모델([finalAsset])이 assets에 있으면 그것을, 없으면 임시 모델([placeholderAsset])을 쓴다.
 * 최종 모델 조건(세 모델 공통, `script/make_placeholder_characters.py` 머리말과 같은 좌표계):
 * - X = 머리(−)→발(+), Y = 바로 누웠을 때 가슴 쪽(위), Z = 사람의 오른쪽. 바로 누워 휴대폰을 얼굴 위에 수평으로 든 기본 자세.
 * - 휴대폰 노드 이름 `Phone`(화면 −Y, 위쪽 −X). 팔 관절은 [CharacterRig.PITCH_JOINT_CANDIDATES] 중 하나.
 */
enum class CharacterModel(val label: String, val finalAsset: String, val placeholderAsset: String) {
    MAN("A. 일반 남성", "models/man.glb", "models/placeholder_man.glb"),
    WOMAN("B. 일반 여성", "models/woman.glb", "models/placeholder_woman.glb"),
    CUTE("C. 귀여운 캐릭터", "models/cute.glb", "models/placeholder_cute.glb");

    /** (불러올 경로, 임시 모델인지). */
    fun resolve(assets: AssetManager): Pair<String, Boolean> {
        val dir = finalAsset.substringBeforeLast('/')
        val name = finalAsset.substringAfterLast('/')
        val hasFinal = runCatching { assets.list(dir)?.contains(name) == true }.getOrDefault(false)
        return if (hasFinal) finalAsset to false else placeholderAsset to true
    }
}

/** 관절 이름 규칙. 임시 모델과 Mixamo 리깅 모델을 모두 지원한다. */
object CharacterRig {
    /** 휴대폰 기울기(위아래)를 표현할 때 함께 돌리는 관절 후보. 앞에서부터 찾은 묶음을 쓴다. */
    val PITCH_JOINT_CANDIDATES: List<List<String>> = listOf(
        listOf("Arms"),
        listOf("mixamorig:RightArm", "mixamorig:LeftArm"),
        listOf("RightArm", "LeftArm")
    )
    const val PHONE_NODE = "Phone"
    /** 몸 회전 피벗 노드(몸통을 지나는 머리–발 축). 없으면 장면 전체를 모델 중심에서 굴린다. */
    const val CHARACTER_NODE = "Character"
    /**
     * 상체 노드(엉덩이 피벗, 자식: 머리·팔). 있으면 고개를 든 자세에서 상체를 세운다(11-29).
     * 없으면 팔만으로 휴대폰 각도를 표현한다.
     */
    const val UPPER_NODE = "Upper"
    /** 메시 없는 노드. translation.y = 옆으로 누울 때 몸을 침대 위로 올리는 높이. */
    const val SIDE_LIFT_NODE = "SideLift"
    /** 화살표 기준점이 되는 머리 노드 후보. 없으면 몸 축의 머리 쪽 끝으로 어림한다. */
    val HEAD_NODES = listOf("Head", "mixamorig:Head")
}
