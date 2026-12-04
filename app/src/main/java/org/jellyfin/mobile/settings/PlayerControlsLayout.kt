package org.jellyfin.mobile.settings

/**
 * 播放控件布局。
 *
 * [CLASSIC]：画面正中一排播放控制（上一集 / 上一章 / 播放暂停 / 下一章 / 下一集），
 * 底排只放音轨 / 字幕 / 倍速 / 选集 / 转屏。
 *
 * [COMPACT]：中间那排整个撤掉，画面中部完全留空。播放暂停与下一集落到底排最左；
 * 竖屏底排只留播放 / 下一集 / 音轨 / 字幕 / 转屏，倍速、选集与章节收进右上角「更多」；
 * 横屏底排左侧再多出上一章 / 下一章，右侧保留完整的五个入口。
 *
 * 默认仍是 [CLASSIC]：新布局先作为可选项，验证稳定后再考虑翻转默认。
 */
enum class PlayerControlsLayout(val key: String) {
    CLASSIC("classic"),
    COMPACT("compact"),
    ;

    companion object {
        /** 未知 key（跨版本残留、被改坏的 DataStore）一律退回 [CLASSIC]。 */
        fun fromKey(key: String?): PlayerControlsLayout = entries.firstOrNull { it.key == key } ?: CLASSIC
    }
}
