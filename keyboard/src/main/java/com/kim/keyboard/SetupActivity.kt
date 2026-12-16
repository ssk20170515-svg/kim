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
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** 설정 화면: 삼성 키보드에서 쓰기 켜기 / 실시간 맞춤법 / 모양 / AI 엔진. */
class SetupActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var overlayStatus: TextView
    private lateinit var statusBig: TextView
    private lateinit var offBox: LinearLayout
    private lateinit var batteryBtn: TextView
    private lateinit var shortcutBox: LinearLayout
    private lateinit var shortcutText: TextView
    private lateinit var freeBtn: TextView
    private lateinit var geminiBtn: TextView
    private lateinit var geminiBox: LinearLayout
    private lateinit var groqBtn: TextView
    private lateinit var rejectStatus: TextView
    private lateinit var ruleField: EditText
    private lateinit var groqBox: LinearLayout
    private lateinit var groqKeyField: EditText
    private lateinit var styleBox: LinearLayout
    private lateinit var keyField: EditText
    private lateinit var modelField: EditText
    private lateinit var testStatus: TextView
    private lateinit var tierStatus: TextView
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
        // 맞춤키보드가 꺼지면 알림으로 알려 주려고 (안드로이드 13부터는 물어봐야 함) — 한 번만
        if (Build.VERSION.SDK_INT >= 33 && !prefs.askedNotify &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            prefs.askedNotify = true
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(32))
        }
        box.addView(text("맞춤키보드", 28f, bold = true))
        box.addView(text("삼성 키보드를 그대로 쓰면서, 키보드 맨 윗줄에서 맞춤법·번역을 바로 해요.", 15f, Ui.sub).pad(bottom = 16))

        // ---------- 삼성 키보드에서 쓰기: 켜짐 / 꺼짐 ----------
        val c1 = card("삼성 키보드에서 쓰기")
        statusBig = text("", 20f, bold = true).pad(bottom = 4)
        c1.addView(statusBig)
        overlayStatus = text("", 13f, Ui.sub).pad(bottom = 10)
        c1.addView(overlayStatus)
        // 꺼져 있을 때만 보이는 켜는 방법
        offBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        offBox.addView(button("켜러 가기 (접근성 설정)") { openA11y() })
        offBox.addView(text(
            "설정 → 접근성 → 설치된 앱 → ‘맞춤키보드 버튼’ → 켜기\n\n" +
                "⚠ 회색으로 막혀 있거나 ‘앱의 액세스가 거부됨’이 뜨면:\n" +
                "아래 버튼 → 오른쪽 위 ⋮ → ‘제한된 설정 허용’ 을 누른 뒤 다시 켜 주세요.\n" +
                "(새 버전을 설치하면 꺼질 수 있어요. 그때도 여기서 다시 켜면 돼요.)",
            13f, Color.parseColor("#C8CAD0")
        ).pad(top = 4, bottom = 8))
        offBox.addView(button("앱 정보 열기 (제한된 설정 허용)", Ui.func) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        })
        c1.addView(offBox)
        // 접근성 '바로가기'가 켜져 있으면 제스처 한 번에 꺼짐 → 끄라고 안내
        shortcutBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        shortcutText = text("", 13f, Color.parseColor("#FFD180")).pad(bottom = 6)
        shortcutBox.addView(shortcutText)
        shortcutBox.addView(button("바로가기 끄러 가기") { openA11y() })
        c1.addView(shortcutBox)
        // 폰이 배터리 아끼려고 앱을 끄면 접근성도 같이 멈춤 → 절전에서 빼 두면 덜 꺼짐
        batteryBtn = button("자꾸 꺼지면: 배터리 절전에서 빼기", Ui.func) { askBatteryExempt() }
        c1.addView(batteryBtn)
        c1.addView(button("써 보기", Ui.func) {
            startActivity(Intent(this, TryActivity::class.java))
        })
        box.addView(c1)

        // ---------- 실시간 맞춤법 ----------
        val c0 = card("실시간 맞춤법")
        c0.addView(text("글을 쓰다가 잠깐 멈추면 알아서 검사해요. 키보드 맨 윗줄에 고칠 곳이 [틀린 말 → 고친 말] 버튼으로 하나씩 나와요.", 14f, Ui.sub).pad(bottom = 10))
        val liveRow = LinearLayout(this)
        liveOnBtn = button("켜기", Ui.func) { setLive(true, prefs.autoApply) }
        liveOffBtn = button("끄기", Ui.func) { setLive(false, prefs.autoApply) }
        liveRow.addView(liveOnBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) })
        liveRow.addView(liveOffBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        c0.addView(liveRow)
        val autoRow = LinearLayout(this)
        autoBtn = button("바로 고치기", Ui.func) { setLive(prefs.liveFix, true) }
        tapBtn = button("눌러서 고치기 (추천)", Ui.func) { setLive(prefs.liveFix, false) }
        autoRow.addView(tapBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) })
        autoRow.addView(autoBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        c0.addView(autoRow)
        c0.addView(text(
            "눌러서 고치기: 고칠 곳 버튼을 누른 것만 바뀌어요. 바꾼 걸 다시 누르면 되돌려요. [모두] 는 한 번에 다, ✕ 는 나머지 무시.\n" +
                "바로 고치기: 멈추면 자동으로 다 바뀜 (되돌리기 가능)\n" +
                "· 되돌리거나 ✕ 로 무시한 표현은 내 말투로 기억해서 다음부터 안 고쳐요.",
            12f, Ui.sub
        ))
        rejectStatus = text("", 12f, Ui.sub).pad(top = 6)
        c0.addView(rejectStatus)
        c0.addView(button("기억한 내 말투 지우기", Ui.func) {
            prefs.rejectedFixes = emptyList()
            refresh()
        })
        box.addView(c0)

        // ---------- 키보드 위에 보이는 모양 ----------
        val cS = card("키보드 위에 보이는 모양")
        val shapeRow = LinearLayout(this)
        val shapeRow2 = LinearLayout(this)
        lineBtn = button("실시간 줄 (추천)", Ui.func) { setStyle(Prefs.STYLE_LINE) }
        iconBtn = button("✓ 아이콘만", Ui.func) { setStyle(Prefs.STYLE_ICON) }
        barBtn = button("버튼 줄", Ui.func) { setStyle(Prefs.STYLE_BAR) }
        bubbleBtn = button("✓ 동그라미", Ui.func) { setStyle(Prefs.STYLE_BUBBLE) }
        shapeRow.addView(lineBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) })
        shapeRow.addView(iconBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        shapeRow2.addView(barBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) })
        shapeRow2.addView(bubbleBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        cS.addView(shapeRow)
        cS.addView(shapeRow2)
        cS.addView(text(
            "실시간 줄: 글을 쓰기 시작하면 삼성 키보드 맨 윗줄에 내가 쓰는 글이 바로 보이고, 고친 곳은 초록색으로 보여요. 글을 안 쓸 때는 아무것도 안 띄워요. ⌄ 를 누르면 접혀서 삼성 아이콘 줄(이모티콘 등)을 쓸 수 있고, 글을 보내면 다시 나와요.\n" +
                "✓ 아이콘만: 맨 윗줄 빈자리에 ✓ 아이콘만. 누르면 맞춤법·번역, 옆으로 끌면 자리 옮기기.\n" +
                "버튼 줄: [✓ 맞춤법][文A 번역] 줄이 늘 보여요.\n" +
                "✓ 동그라미: 화면 아무 데나 옮겨 둘 수 있는 작은 버튼.",
            12f, Ui.sub
        ).pad(bottom = 6))
        cS.addView(button("아이콘 자리 처음으로 (자동으로 빈자리 찾기)", Ui.func) {
            prefs.iconRatio = -1f
            android.widget.Toast.makeText(this, "키보드를 다시 열면 빈자리로 가요", android.widget.Toast.LENGTH_SHORT).show()
        })
        box.addView(cS)

        // ---------- 폰 안 무료 AI ----------
        val cN = card("폰 안 무료 AI (Gemini Nano)")
        cN.addView(text("폰에 들어 있는 AI 로 맞춤법을 고쳐요. 인터넷·API 키·횟수 제한 없이 무료예요. 아래 AI 엔진(Groq·Gemini)을 안 쓰거나, 쓰다가 붐빌 때 이걸로 고쳐요.", 14f, Ui.sub).pad(bottom = 10))
        val ndRow = LinearLayout(this)
        ndOnBtn = button("쓰기", Ui.func) { setOnDevice(true) }
        ndOffBtn = button("안 쓰기", Ui.func) { setOnDevice(false) }
        ndRow.addView(ndOnBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) })
        ndRow.addView(ndOffBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        cN.addView(ndRow)
        ndStatus = text("", 13f, Ui.sub).pad(top = 4)
        cN.addView(ndStatus)
        cN.addView(text("· 자판 오타(버버벅거려→버벅거려)나 말투(ㅋㅋ, ~용)까지 살리는 건 Groq·Gemini 가 더 잘해요. 둘 다 키는 무료예요.", 12f, Ui.sub).pad(top = 4))
        box.addView(cN)

        // ---------- AI 엔진 ----------
        val c3 = card("AI 엔진")
        c3.addView(text(
            "AI 를 켜면 말투 느낌은 살리고 틀린 글자만 고쳐요 (기본 엔진은 표준어로만 고쳐서 말투가 딱딱해질 수 있어요). 번역도 채팅 말투로, ‘말투’ 버튼(공손하게·딱딱하게·다듬기)도 생겨요. Groq 를 추천해요 (무료, 아주 빠름).",
            14f, Ui.sub
        ).pad(bottom = 10))
        val seg = LinearLayout(this)
        freeBtn = button("기본", Ui.func) { setEngine(Prefs.ENGINE_FREE) }
        geminiBtn = button("Gemini", Ui.func) { setEngine(Prefs.ENGINE_GEMINI) }
        groqBtn = button("Groq\n추천·빠름", Ui.func) { setEngine(Prefs.ENGINE_GROQ) }
        seg.addView(freeBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { rightMargin = dp(6) })
        seg.addView(groqBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { rightMargin = dp(6) })
        seg.addView(geminiBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        c3.addView(seg)

        // 맞춤법 스타일 (Gemini)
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
        // 내 규칙: AI 에게 늘 하는 말
        styleBox.addView(text("내 규칙 (AI 에게 늘 하는 말)", 14f, bold = true).pad(top = 8))
        ruleField = EditText(this).apply {
            hint = "예) ㅋㅋ·이모지는 그대로 둬. 회사 사람한테는 존댓말. ‘넘’ 은 고치지 마."
            setText(prefs.customRule)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            textSize = 14f
            minLines = 2
            maxLines = 6
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        styleBox.addView(ruleField)
        styleBox.addView(button("규칙 저장", Ui.func) {
            prefs.customRule = ruleField.text.toString()
            android.widget.Toast.makeText(this, "저장했어요", android.widget.Toast.LENGTH_SHORT).show()
        })
        styleBox.addView(text("맞춤법·말투·번역 모두에서 이 규칙을 먼저 따라요.", 12f, Ui.sub).pad(bottom = 6))
        c3.addView(styleBox)

        // Gemini
        geminiBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        geminiBox.addView(text("Google Gemini API 키 (무료 버전)", 14f, bold = true).pad(top = 8))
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
        // 무료 키인지 확인
        geminiBox.addView(text("요금제", 14f, bold = true).pad(top = 8))
        tierStatus = text("", 13f, Ui.sub).pad(bottom = 6)
        geminiBox.addView(tierStatus)
        geminiBox.addView(button("AI Studio 에서 확인하기", Ui.func) {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey")))
        })
        geminiBox.addView(text(
            "열리는 API 키 목록에서 끝 4자리가 같은 키를 찾아 그 줄의 요금제(Plan) 표시를 보세요.\n" +
                "• ‘Free’(무료) 라고 나오거나 ‘결제 설정(Set up billing)’ 버튼이 있으면 → 무료 키예요. 돈이 나가지 않아요.\n" +
                "• ‘Tier 1’·‘Paid’(유료) 라고 나오면 → 결제가 연결된 키라서 쓴 만큼 청구돼요.\n" +
                "· Gemini 프리미엄 구독과는 따로예요. 구독 중이어도 결제를 따로 연결하지 않았으면 무료 키예요.",
            12f, Ui.sub
        ).pad(bottom = 8))
        c3.addView(geminiBox)

        // Groq
        groqBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        groqBox.addView(text("Groq API 키 (무료)", 14f, bold = true).pad(top = 8))
        groqKeyField = field("gsk_… 로 시작하는 키", prefs.groqKey, password = true)
        groqBox.addView(groqKeyField)
        groqBox.addView(button("무료 키 받기 (Groq Console)", Ui.func) {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://console.groq.com/keys")))
        })
        groqBox.addView(text(
            "구글 계정으로 로그인 → ‘Create API Key’ → 이름은 아무거나 → 나온 키를 복사해서 위 칸에 붙여넣기. 카드 등록 없이 무료예요.\n" +
                "· 답이 아주 빨라요. 무료 한도는 모델마다 따로라서 여러 모델에 나눠 보내요.\n" +
                "· Gemini 키도 넣어 두었으면, Groq 가 한도에 닿을 때 Gemini 가 대신 고쳐요.",
            12f, Ui.sub
        ).pad(bottom = 8))
        groqBox.addView(button("저장하고 테스트") { saveAndTestGroq() })
        c3.addView(groqBox)

        testStatus = text("", 14f, Ui.green)
        c3.addView(testStatus)
        box.addView(c3)

        box.addView(text(
            """
            사용법 (삼성 키보드 맨 윗줄)
            • 쓰다가 멈추면 맞춤법을 알아서 고쳐요 → 고친 곳은 초록색, 되돌리기 가능
            • ✓ 맞춤법: 입력창 글을 검사 → [바꾸기] 누르면 바로 바뀜
            • 文A 번역: 한글은 영어로, 다른 말은 한국어로. 결과 아래에서 언어 바꾸기
            • 말투 (AI 엔진): 공손하게 · 딱딱하게(회사용) · ✨ 다듬기 중 골라서 바꾸기
              ✓ 맞춤법 결과 아래에서도 바로 고를 수 있어요
            • 일부만 하려면 그 부분을 선택한 뒤 버튼

            개인정보
            맞춤법·번역할 때 그 입력창 글만 고르신 엔진(네이버·구글, Gemini, Groq)으로 보내요.
            폰 안 AI 를 쓰면 폰 밖으로 나가지 않아요. 비밀번호 칸에서는 꺼져 있어요.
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
        showTier()
        val rej = prefs.rejectedFixes
        rejectStatus.text = if (rej.isEmpty()) "기억한 내 말투: 아직 없어요"
        else "기억한 내 말투 ${rej.size}개: " + rej.takeLast(8).reversed().joinToString(", ") { it.first } + if (rej.size > 8) " …" else ""
        val a11y = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        val enabled = a11y.contains("$packageName/")
        // 설정에는 켜져 있는데 실제로는 멈춘 경우 (앱이 한 번 죽으면 안드로이드가 '작동 안 함'으로 둠)
        val running = runCatching {
            (getSystemService(ACCESSIBILITY_SERVICE) as android.view.accessibility.AccessibilityManager)
                .getEnabledAccessibilityServiceList(android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                .any { it.resolveInfo?.serviceInfo?.packageName == packageName }
        }.getOrDefault(true)
        val on = enabled && running
        val diag = prefs.diag
        statusBig.setTextColor(if (on) Ui.green else Color.parseColor("#FF8A80"))
        statusBig.text = when {
            on -> "✓ 켜져 있어요"
            enabled -> "⚠ 켜져 있지만 멈춰 있어요"
            else -> "✕ 꺼져 있어요"
        }
        overlayStatus.text = when {
            on -> "아무 앱에서 삼성 키보드로 글을 써 보세요. 맨 윗줄에 쓰는 글과 고친 곳이 보여요."
            enabled -> "폰이 앱을 멈췄어요. 아래 버튼 → ‘맞춤키보드 버튼’을 껐다가 다시 켜 주세요. 그리고 ‘배터리 절전에서 빼기’를 해 두면 덜 꺼져요."
            else -> "아래 버튼을 눌러 ‘맞춤키보드 버튼’을 켜 주세요. 켜야 삼성 키보드 위에 나와요."
        } + "\n" + engineLabel() +
            if (enabled && diag.isNotEmpty()) "\n최근 상태: $diag" else ""
        offBox.visibility = if (on) View.GONE else View.VISIBLE
        val sc = A11yHelp.shortcutOn(this)
        val offs = prefs.offCount
        shortcutText.text = when {
            sc == true -> "⚠ 접근성 ‘바로가기’가 켜져 있어요. 키보드를 치다가 두 손가락이 화면 아래에서 위로 쓸리면 그 제스처 때문에 맞춤키보드가 꺼져요.\n아래 버튼 → 설치된 앱 → ‘맞춤키보드 버튼’ → ‘…바로가기’ 스위치를 꺼 주세요. (‘사용 중’은 켜 둔 채로)"
            sc == null && offs > 0 -> "⚠ 지금까지 ${offs}번 꺼졌어요. 접근성 설정의 ‘맞춤키보드 버튼 바로가기’ 스위치가 켜져 있으면 꺼 주세요. (‘사용 중’은 켜 둔 채로)"
            else -> ""
        }
        shortcutBox.visibility = if (shortcutText.text.isNotEmpty()) View.VISIBLE else View.GONE
        val pm = getSystemService(POWER_SERVICE) as android.os.PowerManager
        batteryBtn.visibility = if (pm.isIgnoringBatteryOptimizations(packageName)) View.GONE else View.VISIBLE

    }

    /** 이 앱의 접근성 설정 화면으로 (안 되면 접근성 첫 화면) */
    private fun openA11y() {
        runCatching { startActivity(A11yHelp.settingsIntent(this)) }.onFailure {
            runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
    }

    /** 배터리 절전에서 빼 달라고 묻기 (안 되면 절전 설정 화면을 엶) */
    private fun askBatteryExempt() {
        val ask = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
        runCatching { startActivity(ask) }.onFailure {
            runCatching { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        }
    }

    private fun setEngine(e: String) {
        prefs.engine = e
        fun paint(v: TextView, sel: Boolean) { v.background = Ui.round(if (sel) Ui.accent else Ui.func, dp(12).toFloat()) }
        paint(freeBtn, e == Prefs.ENGINE_FREE)
        paint(geminiBtn, e == Prefs.ENGINE_GEMINI)
        paint(groqBtn, e == Prefs.ENGINE_GROQ)
        geminiBox.visibility = if (e == Prefs.ENGINE_GEMINI) View.VISIBLE else View.GONE
        groqBox.visibility = if (e == Prefs.ENGINE_GROQ) View.VISIBLE else View.GONE
        styleBox.visibility = if (e != Prefs.ENGINE_FREE) View.VISIBLE else View.GONE
        testStatus.text = ""
        refresh()
    }

    /** 지금 쓰는 엔진 한 줄 (첫 화면에 늘 보임) */
    private fun engineLabel(): String = when {
        prefs.useGroq -> "엔진: Groq · 무료 (…${prefs.groqKey.takeLast(4)})" +
            if (prefs.geminiKey.isNotBlank()) " · 예비: Gemini" else ""
        prefs.engine == Prefs.ENGINE_GROQ -> "엔진: Groq 키가 없어서 기본 엔진(무료)으로 고쳐요"
        prefs.useGemini -> "엔진: Google Gemini API · 무료 버전 (…${prefs.geminiKey.takeLast(4)})"
        prefs.engine == Prefs.ENGINE_GEMINI -> "엔진: Gemini 키가 없어서 기본 엔진(무료)으로 고쳐요"
        else -> "엔진: 기본 (네이버·구글 무료)"
    }

    private fun showTier() {
        val key = prefs.geminiKey
        tierStatus.setTextColor(Ui.sub)
        tierStatus.text = when {
            key.isBlank() -> "키를 넣으면 여기에 요금제가 보여요."
            prefs.geminiTier == "free" -> {
                tierStatus.setTextColor(Ui.green)
                "✓ Google API 무료 버전 (…${key.takeLast(4)})\n구글이 ‘무료 등급’이라고 확인해 줬어요. 돈이 나가지 않아요."
            }
            else -> {
                tierStatus.setTextColor(Ui.green)
                "✓ Google API 무료 버전 (…${key.takeLast(4)})\nAI Studio 에서 결제를 연결하지 않은 키는 무료예요. 결제를 연결한 적이 있으면 아래 버튼으로 확인하세요."
            }
        }
    }

    private fun saveAndTestGroq() {
        prefs.groqKey = groqKeyField.text.toString()
        if (prefs.groqKey.isBlank()) { testStatus.setTextColor(Color.parseColor("#FF6B6B")); testStatus.text = "Groq 키를 넣어 주세요."; return }
        testStatus.setTextColor(Ui.sub)
        testStatus.text = "Groq 테스트 중…"
        val key = prefs.groqKey
        val prompt = TextEngine.spellPrompt(prefs.keepTone, prefs.fixPunct)
        Thread {
            val r = runCatching {
                runCatching { Groq.refreshModels(key) }.onFailure { if (it is Groq.GroqError && it.code == 401) throw it }
                val t0 = System.currentTimeMillis()
                val out = ToneGuard.keep("오늘 넘 피곤햇어용 ㅋㅋㅋ 낼 연락할께~", Groq.generate(key, prompt, "오늘 넘 피곤햇어용 ㅋㅋㅋ 낼 연락할께~"))
                out to (System.currentTimeMillis() - t0)
            }
            runOnUiThread {
                refresh()
                r.onSuccess { (out, ms) ->
                    testStatus.setTextColor(Ui.green)
                    testStatus.text = "✓ Groq 키 정상! (모델: ${Groq.lastModel}, ${"%.1f".format(ms / 1000.0)}초)\n고친 예시: $out"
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
                Gemini.tierHint?.let { prefs.geminiTier = it; Gemini.tierHint = null }
                refresh()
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
