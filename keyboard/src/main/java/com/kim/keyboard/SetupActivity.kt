package com.kim.keyboard

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** 설정 화면: 삼성 키보드 위 버튼 켜기 / 맞춤키보드 켜기 / Gemini 설정 / 써 보기. */
class SetupActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var overlayStatus: TextView
    private lateinit var kbStatus: TextView
    private lateinit var freeBtn: TextView
    private lateinit var geminiBtn: TextView
    private lateinit var geminiBox: LinearLayout
    private lateinit var claudeBtn: TextView
    private lateinit var claudeBox: LinearLayout
    private lateinit var styleBox: LinearLayout
    private lateinit var claudeKeyField: EditText
    private lateinit var opusBtn: TextView
    private lateinit var haikuBtn: TextView
    private lateinit var keyField: EditText
    private lateinit var modelField: EditText
    private lateinit var testStatus: TextView
    private lateinit var keepBtn: TextView
    private lateinit var liveOnBtn: TextView
    private lateinit var liveOffBtn: TextView
    private lateinit var autoBtn: TextView
    private lateinit var tapBtn: TextView
    private lateinit var strictBtn: TextView
    private lateinit var punctOnBtn: TextView
    private lateinit var punctOffBtn: TextView
    private lateinit var lineBtn: TextView
    private lateinit var iconBtn: TextView
    private lateinit var barBtn: TextView
    private lateinit var bubbleBtn: TextView
    private lateinit var ndOnBtn: TextView
    private lateinit var ndOffBtn: TextView
    private lateinit var ndStatus: TextView

    private val bg = Color.parseColor("#1E1F22")
    private val card = Color.parseColor("#2B2C30")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(32))
        }
        box.addView(text("맞춤키보드", 28f, bold = true))
        box.addView(text("키보드 위 버튼으로 맞춤법·번역·다듬기를 바로 해요.", 15f, Ui.sub).pad(bottom = 16))

        // ---------- 실시간 맞춤법 ----------
        val c0 = card("실시간 맞춤법")
        c0.addView(text("글을 쓰다가 잠깐(1초) 멈추면 알아서 검사해서 틀린 곳을 고쳐요. 고친 글자는 초록색으로 보이고, 마음에 안 들면 ‘되돌리기’를 누르세요.", 14f, Ui.sub).pad(bottom = 10))
        val liveRow = LinearLayout(this)
        liveOnBtn = button("켜기", Ui.func) { setLive(true, prefs.autoApply) }
        liveOffBtn = button("끄기", Ui.func) { setLive(false, prefs.autoApply) }
        liveRow.addView(liveOnBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) })
        liveRow.addView(liveOffBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        c0.addView(liveRow)
        val autoRow = LinearLayout(this)
        autoBtn = button("바로 고치기", Ui.func) { setLive(prefs.liveFix, true) }
        tapBtn = button("눌러서 고치기", Ui.func) { setLive(prefs.liveFix, false) }
        autoRow.addView(autoBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) })
        autoRow.addView(tapBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        c0.addView(autoRow)
        c0.addView(text("바로 고치기: 멈추면 자동으로 바뀜 (되돌리기 가능)\n눌러서 고치기: 고친 글을 보여 주고, 눌러야 바뀜\n· Gemini 를 켜면 말투(ㅋㅋ, ~용, 반말)는 그대로 두고 고쳐요.", 12f, Ui.sub))
        box.addView(c0)

        // ---------- 폰 안 무료 AI ----------
        val cN = card("폰 안 무료 AI (Gemini Nano)")
        cN.addView(text("폰에 들어 있는 AI 로 맞춤법을 고쳐요. 인터넷·API 키·횟수 제한 없이 무료예요. 되는 폰이면 맞춤법은 이걸 먼저 쓰고, 안 되는 폰이면 아래 AI 엔진을 써요.", 14f, Ui.sub).pad(bottom = 10))
        val ndRow = LinearLayout(this)
        ndOnBtn = button("쓰기", Ui.func) { setOnDevice(true) }
        ndOffBtn = button("안 쓰기", Ui.func) { setOnDevice(false) }
        ndRow.addView(ndOnBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) })
        ndRow.addView(ndOffBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        cN.addView(ndRow)
        ndStatus = text("", 13f, Ui.sub).pad(top = 4)
        cN.addView(ndStatus)
        cN.addView(text("· 말투(ㅋㅋ, ~용)까지 살리는 건 Gemini·Claude 가 더 잘해요. 그쪽이 좋으면 ‘안 쓰기’를 누르세요.", 12f, Ui.sub).pad(top = 4))
        box.addView(cN)

        // ---------- 방법 1: 삼성 키보드 위에 ----------
        val c1 = card("방법 1 · 삼성 키보드 그대로 쓰기 (추천)")
        c1.addView(text("지금 쓰는 삼성 키보드가 올라오면 맨 윗줄(이모티콘·설정 아이콘 줄)에 ✓ 아이콘이 생겨요.", 14f, Ui.sub).pad(bottom = 10))
        c1.addView(button("접근성에서 ‘맞춤키보드 버튼’ 켜기") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        c1.addView(text(
            "설정 → 접근성 → 설치된 앱 → 맞춤키보드 버튼 → 켜기\n\n" +
                "⚠ 회색으로 막혀서 켜지지 않으면 (안드로이드 13 이상):\n" +
                "아래 버튼 → 오른쪽 위 ⋮ → ‘제한된 설정 허용’ 을 누른 뒤 다시 켜 주세요.",
            13f, Color.parseColor("#C8CAD0")
        ).pad(top = 4, bottom = 8))
        c1.addView(button("앱 정보 열기 (제한된 설정 허용)", Ui.func) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        })
        c1.addView(text("버튼 모양", 14f, bold = true).pad(top = 4))
        val shapeRow = LinearLayout(this)
        val shapeRow2 = LinearLayout(this)
        lineBtn = button("실시간 줄 (추천)", Ui.func) { setStyle(Prefs.STYLE_LINE) }
        iconBtn = button("키보드 아이콘", Ui.func) { setStyle(Prefs.STYLE_ICON) }
        barBtn = button("버튼 줄", Ui.func) { setStyle(Prefs.STYLE_BAR) }
        bubbleBtn = button("✓ 동그라미", Ui.func) { setStyle(Prefs.STYLE_BUBBLE) }
        shapeRow.addView(lineBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) })
        shapeRow.addView(iconBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        shapeRow2.addView(barBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) })
        shapeRow2.addView(bubbleBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        c1.addView(shapeRow)
        c1.addView(shapeRow2)
        c1.addView(text(
            "실시간 줄: 글을 쓰기 시작하면 삼성 키보드 맨 윗줄에 내가 쓰는 글이 바로 보이고, 고친 곳은 초록색으로 보여요. [✓][文A][✨] 버튼도 같이. ⌄ 를 누르면 접혀서 삼성 아이콘 줄(이모티콘 등)을 쓸 수 있어요.\n" +
                "키보드 아이콘: 삼성 키보드 맨 윗줄(이모티콘·설정 아이콘 줄)의 빈자리에 같은 모양 ✓ 아이콘이 들어가요. 누르면 맞춤법·번역, 옆으로 끌면 자리 옮기기.\n" +
                "버튼 줄: [✓ 맞춤법][文A 번역] 줄이 늘 보여요 (⋮ 를 끌어 옮기기).\n" +
                "✓ 동그라미: 화면 아무 데나 옮겨 둘 수 있는 작은 버튼.",
            12f, Ui.sub
        ))
        c1.addView(button("아이콘 자리 처음으로 (자동으로 빈자리 찾기)", Ui.func) {
            prefs.iconRatio = -1f
            android.widget.Toast.makeText(this, "키보드를 다시 열면 빈자리로 가요", android.widget.Toast.LENGTH_SHORT).show()
        })
        c1.addView(button("써 보기 화면 열기", Ui.func) {
            startActivity(Intent(this, TryActivity::class.java))
        })
        overlayStatus = text("", 14f, Ui.green)
        c1.addView(overlayStatus)
        box.addView(c1)

        // ---------- 방법 2: 맞춤키보드 자체 ----------
        val c2 = card("방법 2 · 맞춤키보드로 바꿔 쓰기")
        c2.addView(text("두벌식 한글 키보드 자체에 버튼 막대가 붙어 있어요.", 14f, Ui.sub).pad(bottom = 6))
        c2.addView(text(
            "삼성 갤럭시: 설정 → 일반 → 키보드 목록 및 기본값 → ‘맞춤키보드’ 스위치 켜기\n" +
                "(“입력하는 모든 텍스트를 수집할 수 있습니다” 경고는 안드로이드가 모든 키보드에 띄우는 문구예요 → 확인)\n" +
                "그다음 2번을 눌러 기본 키보드를 맞춤키보드로 고르세요.",
            13f, Color.parseColor("#C8CAD0")
        ).pad(bottom = 10))
        c2.addView(button("1. 설정에서 맞춤키보드 켜기") { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) })
        c2.addView(button("2. 맞춤키보드로 바꾸기") {
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
        })
        kbStatus = text("", 14f, Ui.green)
        c2.addView(kbStatus)
        box.addView(c2)

        // ---------- AI 엔진 ----------
        val c3 = card("AI 엔진")
        c3.addView(text(
            "AI 를 켜면 말투 느낌은 살리고 틀린 글자만 고쳐요 (기본 엔진은 표준어로만 고쳐서 말투가 딱딱해질 수 있어요). 번역도 채팅 말투로, ✨다듬기 버튼도 생겨요.",
            14f, Ui.sub
        ).pad(bottom = 10))
        val seg = LinearLayout(this)
        freeBtn = button("기본", Ui.func) { setEngine(Prefs.ENGINE_FREE) }
        geminiBtn = button("Gemini", Ui.func) { setEngine(Prefs.ENGINE_GEMINI) }
        claudeBtn = button("Claude", Ui.func) { setEngine(Prefs.ENGINE_CLAUDE) }
        seg.addView(freeBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) })
        seg.addView(geminiBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) })
        seg.addView(claudeBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        c3.addView(seg)

        // 맞춤법 스타일 (Gemini·Claude 공통)
        styleBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        styleBox.addView(text("맞춤법 스타일", 14f, bold = true).pad(top = 8))
        val style = LinearLayout(this)
        keepBtn = button("말투 살리기 (추천)", Ui.func) { setKeepTone(true) }
        strictBtn = button("표준어로 꼼꼼히", Ui.func) { setKeepTone(false) }
        style.addView(keepBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) })
        style.addView(strictBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        styleBox.addView(style)
        styleBox.addView(text("말투 살리기: 낼·넘·걍, ~용·~당, ㅋㅋ·이모지는 그대로 두고 틀린 글자만 고쳐요.\n예) 오늘 넘 피곤햇어용 ㅋㅋ 연락할께~ → 오늘 넘 피곤했어용 ㅋㅋ 연락할게~", 12f, Ui.sub).pad(bottom = 6))
        styleBox.addView(text("띄어쓰기·문장부호", 14f, bold = true).pad(top = 4))
        val punctRow = LinearLayout(this)
        punctOnBtn = button("따옴표·마침표까지", Ui.func) { setPunct(true) }
        punctOffBtn = button("띄어쓰기만", Ui.func) { setPunct(false) }
        punctRow.addView(punctOnBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) })
        punctRow.addView(punctOffBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        styleBox.addView(punctRow)
        styleBox.addView(text("띄어쓰기는 늘 고쳐요. ‘따옴표·마침표까지’를 고르면 옮긴 말에 \"따옴표\", 문장 끝에 . ? , 도 넣어요 (ㅋㅋ·이모지로 끝나면 안 붙임).\n예) 걔가 너 진짜 대박이다 이러는거야ㅋㅋ → 걔가 \"너 진짜 대박이다\" 이러는 거야ㅋㅋ", 12f, Ui.sub).pad(bottom = 6))
        c3.addView(styleBox)

        // Gemini
        geminiBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        geminiBox.addView(text("Gemini API 키 (무료)", 14f, bold = true).pad(top = 8))
        keyField = field("AIza… 로 시작하는 키", prefs.geminiKey, password = true)
        geminiBox.addView(keyField)
        geminiBox.addView(button("무료 API 키 받기 (Google AI Studio)", Ui.func) {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey")))
        })
        geminiBox.addView(text("구글 계정으로 들어가서 ‘Create API key’ → 복사해서 위 칸에 붙여넣기", 12f, Ui.sub).pad(bottom = 8))
        geminiBox.addView(text("모델 (보통은 그대로 두세요)", 14f, bold = true))
        modelField = field(Prefs.DEFAULT_MODEL, prefs.geminiModel, password = false)
        geminiBox.addView(modelField)
        geminiBox.addView(button("저장하고 테스트") { saveAndTest() })
        c3.addView(geminiBox)

        // Claude
        claudeBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        claudeBox.addView(text("Claude API 키 (유료, 쓴 만큼)", 14f, bold = true).pad(top = 8))
        claudeKeyField = field("sk-ant-… 로 시작하는 키", prefs.claudeKey, password = true)
        claudeBox.addView(claudeKeyField)
        claudeBox.addView(button("Claude API 키 받기 (Anthropic Console)", Ui.func) {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://console.anthropic.com/settings/keys")))
        })
        claudeBox.addView(text("가입 → 결제 수단 등록(크레딧 충전) → ‘Create Key’ → 복사해서 위 칸에 붙여넣기", 12f, Ui.sub).pad(bottom = 8))
        claudeBox.addView(text("모델", 14f, bold = true))
        val cm = LinearLayout(this)
        opusBtn = button("Opus 5.5\n최고 품질", Ui.func) { setClaudeModel(Claude.OPUS) }
        haikuBtn = button("Haiku 5.5\n빠르고 저렴", Ui.func) { setClaudeModel(Claude.HAIKU) }
        cm.addView(opusBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) })
        cm.addView(haikuBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        claudeBox.addView(cm)
        claudeBox.addView(text(
            "실시간 맞춤법은 멈출 때마다 한 번씩 검사해요. 대략 1,000번 검사에 Opus 약 1만 원, Haiku 약 300원 정도예요 (어림값).\n" +
                "· Gemini 를 고르고 Claude 키도 넣어 두면, Gemini 가 붐빌 때 Claude 가 대신 고쳐요.",
            12f, Ui.sub
        ).pad(bottom = 8))
        claudeBox.addView(button("저장하고 테스트") { saveAndTestClaude() })
        c3.addView(claudeBox)

        testStatus = text("", 14f, Ui.green)
        c3.addView(testStatus)
        box.addView(c3)

        // ---------- 써 보기 ----------
        val c4 = card("써 보기")
        c4.addView(EditText(this).apply {
            hint = "예) 낼 몇시에 만날꺼야? 나 좀 늦을것 같애 ㅠㅠ"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            minLines = 3
            gravity = Gravity.TOP
        })
        box.addView(c4)

        box.addView(text(
            """
            사용법
            • ✓ 맞춤법: 입력창 글을 검사 → [바꾸기] 누르면 바로 바뀜
            • 文A 번역: 한글은 영어로, 다른 말은 한국어로. 결과 아래에서 언어 바꾸기
            • ✨ 다듬기 (Gemini): 뜻과 말투는 그대로, 더 자연스럽게
            • 일부만 하려면 그 부분을 선택한 뒤 버튼

            개인정보
            버튼을 누를 때만 그 입력창 글이 네이버·구글(또는 Gemini)로 전송돼요.
            평소 타자나 다른 화면 내용은 어디로도 보내지 않고, 비밀번호 칸에서는 꺼져 있어요.
            """.trimIndent(), 13f, Color.parseColor("#C8CAD0")
        ).apply { setLineSpacing(0f, 1.3f) }.pad(top = 8))

        val scroll = ScrollView(this).apply {
            setBackgroundColor(bg)
            addView(box)
        }
        // 안드로이드 15 는 화면 끝까지 그려서 상태 표시줄·키보드에 글이 가려짐 → 그만큼 띄우기
        scroll.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            }
            insets
        }
        setContentView(scroll)
        setEngine(prefs.engine)
        setKeepTone(prefs.keepTone)
        setClaudeModel(prefs.claudeModel)
        setLive(prefs.liveFix, prefs.autoApply)
        setStyle(prefs.overlayStyle)
        setPunct(prefs.fixPunct)
        setOnDevice(prefs.useOnDevice)
        if (!prefs.useOnDevice) ndStatus.text = ""
    }

    private fun setLive(on: Boolean, auto: Boolean) {
        prefs.liveFix = on
        prefs.autoApply = auto
        fun paint(v: TextView, sel: Boolean) { v.background = Ui.round(if (sel) Ui.accent else Ui.func, dp(12).toFloat()) }
        paint(liveOnBtn, on); paint(liveOffBtn, !on)
        paint(autoBtn, auto); paint(tapBtn, !auto)
        autoBtn.alpha = if (on) 1f else 0.4f
        tapBtn.alpha = if (on) 1f else 0.4f
    }

    private fun setPunct(on: Boolean) {
        prefs.fixPunct = on
        punctOnBtn.background = Ui.round(if (on) Ui.accent else Ui.func, dp(12).toFloat())
        punctOffBtn.background = Ui.round(if (on) Ui.func else Ui.accent, dp(12).toFloat())
    }

    private fun setStyle(style: String) {
        prefs.overlayStyle = style
        fun paint(v: TextView, sel: Boolean) { v.background = Ui.round(if (sel) Ui.accent else Ui.func, dp(12).toFloat()) }
        paint(lineBtn, style == Prefs.STYLE_LINE)
        paint(iconBtn, style == Prefs.STYLE_ICON)
        paint(barBtn, style == Prefs.STYLE_BAR)
        paint(bubbleBtn, style == Prefs.STYLE_BUBBLE)
    }

    private fun setOnDevice(on: Boolean) {
        prefs.useOnDevice = on
        ndOnBtn.background = Ui.round(if (on) Ui.accent else Ui.func, dp(12).toFloat())
        ndOffBtn.background = Ui.round(if (on) Ui.func else Ui.accent, dp(12).toFloat())
        if (on) checkOnDevice()
    }

    private fun checkOnDevice() {
        ndStatus.setTextColor(Ui.sub)
        ndStatus.text = "이 폰에서 되는지 확인 중…"
        Thread {
            val st = OnDevice.check(this)
            runOnUiThread {
                ndStatus.setTextColor(if (st == OnDevice.Status.UNAVAILABLE) Color.parseColor("#FF8A80") else Ui.green)
                ndStatus.text = when (st) {
                    OnDevice.Status.AVAILABLE -> "✓ 이 폰에서 돼요! 맞춤법은 폰 안 AI 로 무료로 고쳐요."
                    OnDevice.Status.DOWNLOADING, OnDevice.Status.DOWNLOADABLE ->
                        "⬇ AI 모델을 내려받는 중이에요 (와이파이 권장). 끝나면 자동으로 써요. 그동안은 다른 엔진을 써요."
                    else -> "이 폰에서는 아직 안 돼요 (Google AICore 미지원). 아래 AI 엔진을 써요."
                }
            }
        }.start()
    }

    private fun setKeepTone(keep: Boolean) {
        prefs.keepTone = keep
        keepBtn.background = Ui.round(if (keep) Ui.accent else Ui.func, dp(12).toFloat())
        strictBtn.background = Ui.round(if (keep) Ui.func else Ui.accent, dp(12).toFloat())
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) refresh()
    }

    private fun refresh() {
        val a11y = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        val on = a11y.contains("$packageName/")
        val diag = prefs.diag
        overlayStatus.setTextColor(if (on) Ui.green else Color.parseColor("#FF8A80"))
        overlayStatus.text = (if (on) "✓ 켜져 있어요. 아무 앱에서 키보드를 올려 보세요." else "✕ 접근성에서 ‘맞춤키보드 버튼’이 꺼져 있어요. 위 버튼으로 켜 주세요.") +
            if (diag.isNotEmpty()) "\n최근 상태: $diag" else ""

        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        val enabled = imm.enabledInputMethodList.any { it.packageName == packageName }
        val current = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            ?.startsWith("$packageName/") == true
        // 휴대폰이 이 키보드를 알아봤는지 (켜기 전이라도 설치된 키보드 목록에 있어야 함)
        val registered = imm.inputMethodList.any { it.packageName == packageName }
        kbStatus.setTextColor(if (registered) Ui.green else Color.parseColor("#FF6B6B"))
        kbStatus.text = when {
            current -> "✓ 지금 맞춤키보드를 쓰는 중이에요."
            enabled -> "✓ 켜졌어요. 2번을 눌러 맞춤키보드를 고르세요."
            registered -> "휴대폰이 맞춤키보드를 찾았어요 ✓ 아직 꺼져 있어요 → 1번을 눌러 ‘맞춤키보드’ 스위치를 켜세요."
            else -> "⚠ 휴대폰이 아직 맞춤키보드를 못 찾았어요. 휴대폰을 껐다 켠 뒤 이 화면을 다시 열어 주세요."
        }
    }

    private fun setEngine(e: String) {
        prefs.engine = e
        fun paint(v: TextView, sel: Boolean) { v.background = Ui.round(if (sel) Ui.accent else Ui.func, dp(12).toFloat()) }
        paint(freeBtn, e == Prefs.ENGINE_FREE)
        paint(geminiBtn, e == Prefs.ENGINE_GEMINI)
        paint(claudeBtn, e == Prefs.ENGINE_CLAUDE)
        geminiBox.visibility = if (e == Prefs.ENGINE_GEMINI) View.VISIBLE else View.GONE
        // Claude 칸은 Gemini 를 골랐을 때도 보여 줌 (붐빌 때 대신 쓸 예비 키)
        claudeBox.visibility = if (e != Prefs.ENGINE_FREE) View.VISIBLE else View.GONE
        styleBox.visibility = if (e != Prefs.ENGINE_FREE) View.VISIBLE else View.GONE
        testStatus.text = ""
    }

    private fun setClaudeModel(m: String) {
        prefs.claudeModel = m
        opusBtn.background = Ui.round(if (m == Claude.OPUS) Ui.accent else Ui.func, dp(12).toFloat())
        haikuBtn.background = Ui.round(if (m == Claude.HAIKU) Ui.accent else Ui.func, dp(12).toFloat())
    }

    private fun saveAndTestClaude() {
        prefs.claudeKey = claudeKeyField.text.toString()
        if (prefs.claudeKey.isBlank()) { testStatus.setTextColor(Color.parseColor("#FF6B6B")); testStatus.text = "Claude API 키를 넣어 주세요."; return }
        testStatus.setTextColor(Ui.sub)
        testStatus.text = "Claude 테스트 중…"
        val key = prefs.claudeKey
        val model = prefs.claudeModel
        val prompt = TextEngine.spellPrompt(prefs.keepTone, prefs.fixPunct)
        Thread {
            val r = runCatching { Claude.generate(key, model, prompt, "오늘 넘 피곤햇어용 ㅋㅋㅋ 낼 연락할께~") }
            runOnUiThread {
                r.onSuccess {
                    testStatus.setTextColor(Ui.green)
                    testStatus.text = "✓ Claude 키 정상! (모델: $model)\n고친 예시: $it"
                }.onFailure {
                    testStatus.setTextColor(Color.parseColor("#FF6B6B"))
                    testStatus.text = "✕ ${it.message}"
                }
            }
        }.start()
    }

    private fun saveAndTest() {
        prefs.geminiKey = keyField.text.toString()
        prefs.geminiModel = modelField.text.toString()
        if (prefs.geminiKey.isBlank()) { testStatus.setTextColor(Color.parseColor("#FF6B6B")); testStatus.text = "API 키를 넣어 주세요."; return }
        testStatus.setTextColor(Ui.sub)
        testStatus.text = "테스트 중…"
        val key = prefs.geminiKey
        val model = prefs.geminiModel
        Thread {
            val r = runCatching {
                Gemini.generate(key, model, TextEngine.spellPrompt(prefs.keepTone, prefs.fixPunct), "오늘 넘 피곤햇어용 ㅋㅋㅋ 낼 연락할께~")
            }
            runOnUiThread {
                r.onSuccess {
                    testStatus.setTextColor(Ui.green)
                    testStatus.text = "✓ 키 정상! (모델: ${Gemini.lastModel})\n고친 예시: $it"
                }.onFailure {
                    testStatus.setTextColor(Color.parseColor("#FF6B6B"))
                    testStatus.text = "✕ ${it.message}"
                }
            }
        }.start()
    }

    // ---------- 작은 부품 ----------

    private fun card(title: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = Ui.round(card, dp(16).toFloat())
        setPadding(dp(16), dp(14), dp(16), dp(14))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(14) }
        addView(text(title, 17f, bold = true).pad(bottom = 6))
    }

    private fun text(s: String, size: Float, color: Int = Color.WHITE, bold: Boolean = false) =
        TextView(this).apply {
            text = s
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    private fun TextView.pad(top: Int = 0, bottom: Int = 0) = apply { setPadding(0, dp(top), 0, dp(bottom)) }

    private fun field(hint: String, value: String, password: Boolean) = EditText(this).apply {
        this.hint = hint
        setText(value)
        setTextColor(Color.WHITE)
        setHintTextColor(Color.GRAY)
        isSingleLine = true
        inputType = if (password) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    }

    private fun button(s: String, color: Int = Ui.accent, click: () -> Unit) = TextView(this).apply {
        text = s
        textSize = 16f
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        typeface = Typeface.DEFAULT_BOLD
        setPadding(dp(14), dp(14), dp(14), dp(14))
        background = Ui.round(color, dp(12).toFloat())
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) }
        setOnClickListener { click() }
    }

    private fun dp(v: Int) = Ui.dp(this, v)
}
