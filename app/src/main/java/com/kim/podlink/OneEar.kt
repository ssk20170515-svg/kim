package com.kim.podlink

import android.content.Context
import android.os.Build
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.lsposed.hiddenapibypass.HiddenApiBypass

/**
 * 자동 귀 감지의 '뺀 쪽은 소리 안 나게' 부분 (실험):
 * 에어팟을 한쪽만 끼면 휴대폰 소리를 모노로 바꾸고, 좌우 균형을 낀 쪽으로 몰아서
 * 뺀 쪽은 조용해지고 낀 쪽에서 전체 소리가 나오게 한다. 양쪽 다 끼거나 연결이 끊기면 원래대로.
 *
 * 안드로이드 접근성의 '모노 오디오' / '좌우 음향 균형'과 같은 기능을 잠깐 켜는 방식이다.
 *
 * 에어팟은 착용 정보를 '주 유닛 / 보조 유닛' 순서로만 알려줘서, 어느 쪽이 왼쪽인지 따로 알아내야 한다.
 *  - 한쪽을 케이스에 넣으면 그쪽이 충전 중이 되므로 자동으로 알아낸다
 *  - 또는 화면에서 "지금 낀 쪽: 왼쪽/오른쪽"을 눌러 알려준다
 */
object OneEarRouter {
    private const val PREFS = "one_ear"

    private val _primaryIsLeft = MutableStateFlow<Boolean?>(null)
    /** 주 유닛이 왼쪽인지. 모르면 null */
    val primaryIsLeft: StateFlow<Boolean?> = _primaryIsLeft

    private val _state = MutableStateFlow<String?>(null)
    /** 화면 표시용: 지금 소리 방향 */
    val state: StateFlow<String?> = _state

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    private var lastEar: Pair<Int, Int>? = null
    private var lastEarChangeAt = 0L
    private var learnedThisSession = false
    private var balanceOk = true

    /** '자동 귀 감지'를 켜면 같이 동작 (아이폰처럼 뺀 쪽은 소리가 안 나게) */
    fun enabled(context: Context) = EarDetection.enabled(context)

    // ---- 처음 한 번 '낀 쪽이 왼쪽/오른쪽?'을 알림으로 물어보기 ----
    const val ACTION_TEACH = "com.kim.podlink.TEACH_SIDE"
    const val EXTRA_LEFT = "left"
    const val ASK_CHANNEL = "ear_side"
    private const val ASK_ID = 3
    private var askedThisSession = false

    private fun ask(context: Context) {
        if (askedThisSession) return
        askedThisSession = true
        fun action(left: Boolean) = android.app.PendingIntent.getService(
            context, if (left) 21 else 22,
            android.content.Intent(context, PodService::class.java).setAction(ACTION_TEACH).putExtra(EXTRA_LEFT, left),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = androidx.core.app.NotificationCompat.Builder(context, ASK_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_pods)
            .setContentTitle("지금 귀에 낀 에어팟은 어느 쪽인가요?")
            .setContentText("알려주면 그쪽으로만 소리가 나요 (처음 한 번만)")
            .addAction(0, "왼쪽", action(true))
            .addAction(0, "오른쪽", action(false))
            .setAutoCancel(true)
            .setPriority(androidx.core.app.NotificationCompat.PRIORITY_HIGH)
            .build()
        try {
            context.getSystemService(android.app.NotificationManager::class.java)?.notify(ASK_ID, n)
        } catch (_: SecurityException) {
        }
    }

    private fun cancelAsk(context: Context) {
        context.getSystemService(android.app.NotificationManager::class.java)?.cancel(ASK_ID)
    }

    /** 에어팟 착용 상태: 0 귀, 1 밖, 2 케이스 */
    @Synchronized
    fun onEar(context: Context, primary: Int, secondary: Int) {
        val now = SystemClock.elapsedRealtime()
        val prev = lastEar
        if (prev == null) {
            // 새로 연결됨: 지난번에 여러 번 같은 결과였으면 그 값으로 시작
            val p = prefs(context)
            if (_primaryIsLeft.value == null && p.getInt("streak", 0) >= 2 && p.contains("guess")) {
                _primaryIsLeft.value = p.getBoolean("guess", true)
            }
        } else if (prev != (primary to secondary)) {
            // 두 값이 서로 자리만 바꿨으면 주/보조 유닛 역할이 바뀐 것
            if (prev.first != prev.second && primary == prev.second && secondary == prev.first) {
                _primaryIsLeft.value = _primaryIsLeft.value?.not()
            }
            lastEarChangeAt = now
        }
        lastEar = primary to secondary
        apply(context)
    }

    /** 배터리 정보의 충전 상태로 왼쪽/오른쪽 알아내기 (케이스에 들어간 쪽 = 충전 중인 쪽) */
    @Synchronized
    fun onBattery(context: Context, leftCharging: Boolean, rightCharging: Boolean) {
        val (p, s) = lastEar ?: return
        if (leftCharging == rightCharging) return
        if ((p == 2) == (s == 2)) return
        // 방금 넣었다 뺐다 한 직후의 값은 아직 안 바뀌었을 수 있어서 1초 기다린다
        if (SystemClock.elapsedRealtime() - lastEarChangeAt < 1_000) return
        val v = if (p == 2) leftCharging else !leftCharging
        learn(context, v)
    }

    /** 사용자가 알려줌: 지금 낀 쪽이 왼쪽인지 */
    @Synchronized
    fun teach(context: Context, wornIsLeft: Boolean) {
        val (p, s) = lastEar ?: return
        val pIn = p == 0
        if (pIn == (s == 0)) return
        learn(context, if (pIn) wornIsLeft else !wornIsLeft)
    }

    /** 사용자가 '반대예요'를 누름 */
    @Synchronized
    fun flip(context: Context) {
        val v = _primaryIsLeft.value ?: return
        learn(context, !v)
    }

    private fun learn(context: Context, primaryLeft: Boolean) {
        val changed = _primaryIsLeft.value != primaryLeft
        _primaryIsLeft.value = primaryLeft
        cancelAsk(context)
        if (!learnedThisSession) {
            // 연결할 때마다 같은 결과가 나오면 다음부터는 처음부터 그 값을 쓴다
            learnedThisSession = true
            val p = prefs(context)
            val streak = if (p.contains("guess") && p.getBoolean("guess", true) == primaryLeft) p.getInt("streak", 0) + 1 else 1
            p.edit().putBoolean("guess", primaryLeft).putInt("streak", streak).apply()
        }
        if (changed) apply(context)
    }

    /** 스위치를 켜거나 끌 때 */
    @Synchronized
    fun refresh(context: Context) = apply(context)

    /** 에어팟 연결이 끊김 → 원래대로 */
    @Synchronized
    fun onDisconnected(context: Context) {
        lastEar = null
        learnedThisSession = false
        askedThisSession = false
        cancelAsk(context)
        _primaryIsLeft.value = null
        restore(context)
    }

    private fun apply(context: Context) {
        val ear = lastEar
        if (!enabled(context) || ear == null) {
            restore(context)
            return
        }
        val pIn = ear.first == 0
        val sIn = ear.second == 0
        // 양쪽 다 귀에서 뺐는데 케이스에는 안 넣음 → 소리를 휴대폰 스피커로
        if (!pIn && !sIn && !(ear.first == 2 && ear.second == 2)) {
            restore(context)
            val err = forceSpeaker(context, true)
            _state.value = if (err == null) "양쪽 다 뺌 → 휴대폰 스피커로 소리" else null
            if (err != null) _error.value = "휴대폰 스피커로 바꾸기가 막혔어요 ($err)"
            return
        }
        if (pIn == sIn) {
            restore(context)
            return
        }
        val pl = _primaryIsLeft.value
        if (pl == null) {
            ask(context)
            // 왼/오를 모르면 모노만 (양쪽에서 같은 전체 소리)
            if (set(context, true, 0f)) _state.value = "한쪽 착용 · 모노(양쪽 같은 소리). 왼쪽/오른쪽을 알려주면 뺀 쪽은 조용해져요"
        } else {
            val leftIn = if (pIn) pl else !pl
            if (set(context, true, if (leftIn) -1f else 1f)) {
                val side = if (leftIn) "왼쪽" else "오른쪽"
                _state.value = if (balanceOk) "${side}만 착용 → ${side}으로만 소리" else "${side}만 착용 · 모노만 적용 (좌우 균형은 막혀 있음)"
            }
        }
    }

    /** 원래 휴대폰 설정으로 되돌리기 (서비스 시작 때도 불러서, 앱이 꺼졌다 켜져도 안전하게) */
    @Synchronized
    fun restore(context: Context) {
        _state.value = null
        val p = prefs(context)
        if (p.getBoolean("forced", false)) forceSpeaker(context, false)
        if (!p.getBoolean("routed", false)) return
        callMono(p.getBoolean("orig_mono", false))
        callBalance(p.getFloat("orig_balance", 0f))
        p.edit().putBoolean("routed", false).apply()
    }

    private fun set(context: Context, mono: Boolean, balance: Float): Boolean {
        val p = prefs(context)
        if (!p.getBoolean("routed", false)) {
            p.edit()
                .putBoolean("orig_mono", getMono() ?: false)
                .putFloat("orig_balance", getBalance() ?: 0f)
                .putBoolean("routed", true)
                .apply()
        }
        val r1 = callMono(mono)
        val r2 = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) callBalance(balance) else "안드로이드 10 이상 필요"
        balanceOk = r2 == null
        if (r1 != null || (r2 != null && balance != 0f)) {
            _error.value = "이 휴대폰이 소리 방향 바꾸기를 막았어요 (모노: ${r1 ?: "ok"}, 균형: ${r2 ?: "ok"})"
            if (r1 != null) {
                restore(context)
                return false
            }
        } else {
            _error.value = null
        }
        return true
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ---- 휴대폰 소리 설정 (숨은 API: android.media.AudioSystem) ----

    private val audioSystem: Class<*>? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                HiddenApiBypass.addHiddenApiExemptions("Landroid/media/AudioSystem;")
            } catch (_: Throwable) {
            }
        }
        try {
            Class.forName("android.media.AudioSystem")
        } catch (_: Throwable) {
            null
        }
    }

    /** 성공하면 null, 실패하면 이유 */
    private fun callMono(on: Boolean): String? = invoke("setMasterMono", Boolean::class.javaPrimitiveType!!, on)

    private fun callBalance(v: Float): String? = invoke("setMasterBalance", Float::class.javaPrimitiveType!!, v)

    /**
     * 미디어 소리를 블루투스 대신 휴대폰으로 (안드로이드 내부의 'A2DP 끄기' 설정, 숨은 API).
     * 성공하면 null, 실패하면 이유
     */
    private fun forceSpeaker(context: Context, on: Boolean): String? {
        val r = try {
            // FOR_MEDIA = 1, FORCE_NO_BT_A2DP = 10, FORCE_NONE = 0
            val res = audioSystem!!.getMethod("setForceUse", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                .invoke(null, 1, if (on) 10 else 0)
            if (res is Int && res != 0) "코드 $res" else null
        } catch (t: Throwable) {
            (t.cause ?: t).javaClass.simpleName.take(20)
        }
        prefs(context).edit().putBoolean("forced", on && r == null).apply()
        return r
    }

    private fun invoke(name: String, type: Class<*>, arg: Any): String? = try {
        val r = audioSystem!!.getMethod(name, type).invoke(null, arg)
        if (r is Int && r != 0) "코드 $r" else null
    } catch (t: Throwable) {
        (t.cause ?: t).javaClass.simpleName.take(20)
    }

    private fun getMono(): Boolean? = try {
        audioSystem!!.getMethod("getMasterMono").invoke(null) as? Boolean
    } catch (_: Throwable) {
        null
    }

    private fun getBalance(): Float? = try {
        audioSystem!!.getMethod("getMasterBalance").invoke(null) as? Float
    } catch (_: Throwable) {
        null
    }
}
