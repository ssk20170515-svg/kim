package com.kim.keyboard

import android.content.Context

/** 앱 설정 (키보드·떠 있는 버튼·설정 화면이 함께 씀). */
class Prefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    init {
        // 예전 버전의 Claude 키·설정은 지운다
        if (sp.contains("claude_key") || sp.contains("claude_model")) {
            sp.edit().remove("claude_key").remove("claude_model").apply()
        }
        // 1.24: 실시간 맞춤법은 '눌러서 고치기'(고칠 곳을 하나씩 눌러서 바꾸기)를 기본으로
        if (!sp.getBoolean("tap_default_v124", false)) {
            sp.edit().putBoolean("auto_apply", false).putBoolean("tap_default_v124", true).apply()
        }
    }

    /** "free" = 네이버·구글 공개 주소, "gemini" = Gemini API */
    var engine: String
        get() = (sp.getString("engine", ENGINE_FREE) ?: ENGINE_FREE).let { if (it == "claude") ENGINE_FREE else it }
        set(v) = sp.edit().putString("engine", v).apply()

    var geminiKey: String
        get() = sp.getString("gemini_key", "") ?: ""
        set(v) {
            // 키가 바뀌면 무료 확인 결과도 처음부터
            if (v.trim() != geminiKey) sp.edit().putString("gemini_tier", "").apply()
            sp.edit().putString("gemini_key", v.trim()).apply()
        }

    /** "" = 아직 모름, "free" = 구글이 무료 등급이라고 알려 옴 */
    var geminiTier: String
        get() = sp.getString("gemini_tier", "") ?: ""
        set(v) = sp.edit().putString("gemini_tier", v).apply()

    var geminiModel: String
        get() = sp.getString("gemini_model", DEFAULT_MODEL)?.ifBlank { DEFAULT_MODEL } ?: DEFAULT_MODEL
        set(v) = sp.edit().putString("gemini_model", v.trim()).apply()

    /** 맞춤법: true = 말투 살리기, false = 표준어로 꼼꼼히 */
    var keepTone: Boolean
        get() = sp.getBoolean("keep_tone", true)
        set(v) = sp.edit().putBoolean("keep_tone", v).apply()

    /** 띄어쓰기에 더해 문장부호(따옴표·마침표·쉼표)까지 바르게 */
    var fixPunct: Boolean
        get() = sp.getBoolean("fix_punct", true)
        set(v) = sp.edit().putBoolean("fix_punct", v).apply()

    /** 실시간 맞춤법 (쓰다 멈추면 자동 검사) */
    var liveFix: Boolean
        get() = sp.getBoolean("live_fix", true)
        set(v) = sp.edit().putBoolean("live_fix", v).apply()

    /** true = 바로 고치기(되돌리기 가능), false = 고친 글을 보여 주고 눌러야 고침 */
    var autoApply: Boolean
        get() = sp.getBoolean("auto_apply", false)
        set(v) = sp.edit().putBoolean("auto_apply", v).apply()

    /** 폰 안 AI(Gemini Nano)가 되는 폰이면 맞춤법은 그걸 먼저 씀 (무료·무제한) */
    var useOnDevice: Boolean
        get() = sp.getBoolean("on_device", true)
        set(v) = sp.edit().putBoolean("on_device", v).apply()

    /** 키보드 위 버튼 모양: 삼성 키보드 아이콘처럼 / 버튼 줄 / 작은 ✓ 동그라미 */
    var overlayStyle: String
        get() = sp.getString("overlay_style", null)
            ?: if (sp.getBoolean("always_bar", true)) STYLE_LINE else STYLE_BUBBLE
        set(v) = sp.edit().putString("overlay_style", v).apply()

    /** 아이콘 자리: 키보드 너비에서 왼쪽부터의 비율 (0~1). 음수면 자동(빈자리) */
    var iconRatio: Float
        get() = sp.getFloat("icon_ratio", -1f)
        set(v) = sp.edit().putFloat("icon_ratio", v).apply()

    /** 버튼 줄 위치: 화면 오른쪽 끝에서 떨어진 거리(px) */
    var barRight: Int
        get() = sp.getInt("bar_right", -1)
        set(v) = sp.edit().putInt("bar_right", v).apply()

    /** 떠 있는 버튼 서비스의 최근 상태 (문제 찾기용) */
    /** 마지막으로 고른 말투 바꾸기 (polite / formal / polish) */
    var lastStyle: String
        get() = sp.getString("last_style", "polite") ?: "polite"
        set(v) = sp.edit().putString("last_style", v).apply()

    /** 사용자가 "이건 고치지 마" 한 것들 (원래 → 고친 글). 다음부터 안 고치고, AI 에게도 알려 줌 */
    var rejectedFixes: List<Pair<String, String>>
        get() = (sp.getString("rejected_fixes", "") ?: "").split('\n').mapNotNull { line ->
            line.split('\u0001').takeIf { it.size == 2 && it[0].isNotBlank() }?.let { it[0] to it[1] }
        }
        set(v) = sp.edit().putString("rejected_fixes", v.distinct().takeLast(200).joinToString("\n") { "${it.first}\u0001${it.second}" }).apply()

    fun rejectFix(old: String, new: String) {
        val o = old.trim(); val n = new.trim()
        if (o.isEmpty() || o == n) return
        rejectedFixes = rejectedFixes.filter { it != (o to n) } + (o to n)
    }

    /** 내 규칙: AI 에게 늘 하는 말 (맞춤법·말투·번역 모두에 먼저 적용) */
    var customRule: String
        get() = sp.getString("custom_rule", "") ?: ""
        set(v) = sp.edit().putString("custom_rule", v.trim()).apply()

    var diag: String
        get() = sp.getString("diag", "") ?: ""
        set(v) = sp.edit().putString("diag", v).apply()

    val useGemini: Boolean get() = engine == ENGINE_GEMINI && geminiKey.isNotBlank()

    /** Groq 무료 키 (gsk_…) */
    var groqKey: String
        get() = sp.getString("groq_key", "") ?: ""
        set(v) = sp.edit().putString("groq_key", v.trim()).apply()

    val useGroq: Boolean get() = engine == ENGINE_GROQ && groqKey.isNotBlank()

    /** 떠 있는 버튼 위치: 화면 왼쪽에서 x(px), 키보드 위쪽에서 dy(px) 만큼 위 */
    var bubbleX: Int
        get() = sp.getInt("bubble_x", -1)
        set(v) = sp.edit().putInt("bubble_x", v).apply()
    var bubbleDy: Int
        get() = sp.getInt("bubble_dy", -1)
        set(v) = sp.edit().putInt("bubble_dy", v).apply()

    /** 접근성이 저절로 꺼진 횟수 (설정 화면 안내용) */
    var offCount: Int
        get() = sp.getInt("off_count", 0)
        set(v) = sp.edit().putInt("off_count", v).apply()

    /** 알림 권한을 한 번 물어봤는지 */
    var askedNotify: Boolean
        get() = sp.getBoolean("asked_notify", false)
        set(v) = sp.edit().putBoolean("asked_notify", v).apply()

    /** 삼성 도구 줄 자리 (키보드 너비마다: 키보드 위쪽에서 가운데까지 거리, 아이콘 크기). 다음에 키보드를 열면 바로 그 자리에 */
    fun toolbarGeo(imeWidth: Int): Pair<Int, Int>? =
        sp.getString("tb_geo_$imeWidth", null)?.split(',')?.takeIf { it.size == 2 }
            ?.let { p -> p[0].toIntOrNull()?.let { a -> p[1].toIntOrNull()?.let { b -> a to b } } }

    fun setToolbarGeo(imeWidth: Int, dy: Int, size: Int) {
        if (toolbarGeo(imeWidth) != (dy to size)) sp.edit().putString("tb_geo_$imeWidth", "$dy,$size").apply()
    }

    companion object {
        const val STYLE_LINE = "line"
        const val STYLE_ICON = "icon"
        const val STYLE_BAR = "bar"
        const val STYLE_BUBBLE = "bubble"
        const val ENGINE_FREE = "free"
        const val ENGINE_GEMINI = "gemini"
        const val ENGINE_GROQ = "groq"
        const val DEFAULT_MODEL = "gemini-flash-latest"
    }
}
