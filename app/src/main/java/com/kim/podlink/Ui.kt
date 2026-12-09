package com.kim.podlink

import android.os.SystemClock
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val Bg = Color(0xFF0E1116)
private val CardBg = Color(0xFF161B22)
private val Track = Color(0xFF2A3038)
private val Green = Color(0xFF34C759)
private val Orange = Color(0xFFFF9F0A)
private val Red = Color(0xFFFF453A)
private val Blue = Color(0xFF0A84FF)
private val Yellow = Color(0xFFFFD60A)
private val TextMain = Color(0xFFF2F4F7)
private val TextSub = Color(0xFF8B949E)

@Composable
fun PodLinkTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Blue,
            background = Bg,
            surface = CardBg,
            onBackground = TextMain,
            onSurface = TextMain,
        ),
        content = content,
    )
}

private fun levelColor(v: Int?) = when {
    v == null -> Track
    v <= 10 -> Red
    v <= 20 -> Orange
    else -> Green
}

@Composable
fun PodLinkScreen(
    state: PodsState,
    connectedName: String?,
    connected: Boolean,
    otherDeviceName: String?,
    systemBattery: Int?,
    diag: Diag,
    batteryDiag: String,
    lastLocation: SavedLocation?,
    leftBehindAlert: Boolean,
    onLeftBehindAlertChange: (Boolean) -> Unit,
    swapSides: Boolean,
    onSwapSidesChange: (Boolean) -> Unit,
    onOpenMap: (SavedLocation, Boolean) -> Unit,
    playing: FindSoundPlayer.Side?,
    permsGranted: Boolean,
    locationOn: Boolean,
    batteryOptIgnored: Boolean,
    keepRunning: Boolean,
    onRequestPermissions: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onOpenBluetoothSettings: () -> Unit,
    onOpenLocationSettings: () -> Unit,
    onRequestBatteryOpt: () -> Unit,
    onKeepRunningChange: (Boolean) -> Unit,
    onPlay: (FindSoundPlayer.Side) -> Unit,
    onStopSound: () -> Unit,
) {
    val now by produceState(SystemClock.elapsedRealtime()) {
        while (true) {
            delay(1_000)
            value = SystemClock.elapsedRealtime()
        }
    }
    val s = state.status
    // 30초 넘게 신호가 없으면 지금 상태가 아닐 수 있으니 회색으로 표시
    val stale = s == null || now - s.timestampMs > 30_000
    val model = s?.model ?: connectedName?.takeIf { it.contains("pods", true) } ?: "AirPods"

    Column(
        Modifier
            .fillMaxSize()
            .background(Bg)
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(model, color = TextMain, fontSize = 30.sp, fontWeight = FontWeight.Bold)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(9.dp).clip(CircleShape).background(if (connected) Green else TextSub))
            Spacer(Modifier.width(8.dp))
            Text(
                buildString {
                    append(
                        when {
                            connected -> "연결됨 · ${connectedName ?: model}"
                            state.aapActive -> "연결됨 · $model"
                            otherDeviceName != null -> "에어팟 연결 안 됨 · 지금은 '$otherDeviceName'에 연결됨"
                            else -> "연결 안 됨 · $model"
                        },
                    )
                    if (connected && state.aapActive) append(" · 정밀 배터리")
                    else if (connected && systemBattery != null) append(" · 🔋$systemBattery%")
                },
                color = TextSub, fontSize = 15.sp,
            )
        }

        if (!permsGranted) {
            NoticeCard(
                title = "권한이 필요해요",
                body = "에어팟이 보내는 배터리 신호(블루투스)를 받으려면 '주변 기기' 와 '위치' 권한이 필요해요. " +
                    "위치 정보는 저장하거나 전송하지 않아요.",
                primary = "권한 허용" to onRequestPermissions,
                secondary = "설정 열기" to onOpenAppSettings,
            )
        } else {
            if (state.error == "블루투스가 꺼져 있어요") {
                NoticeCard("블루투스가 꺼져 있어요", "블루투스를 켜야 에어팟 배터리를 볼 수 있어요.", "블루투스 설정" to onOpenBluetoothSettings)
            }
            if (!locationOn) {
                NoticeCard("위치(GPS)가 꺼져 있어요", "안드로이드는 위치가 꺼져 있으면 블루투스 신호 검색을 막아요. 빠른 설정에서 '위치'를 켜 주세요.", "위치 설정" to onOpenLocationSettings)
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            PodCard("왼쪽", s?.left, s?.leftCharging == true, s?.leftInEar == true, stale, Modifier.weight(1f))
            PodCard("오른쪽", s?.right, s?.rightCharging == true, s?.rightInEar == true, stale, Modifier.weight(1f))
        }

        CaseCard(s?.case ?: state.lastCase, isLive = s?.case != null && !stale, charging = s?.caseCharging == true)

        LiveLabel(state, now, connected)
        val aapLinked by AapClient.linked.collectAsState()
        val ear by AapClient.ear.collectAsState()
        if (connected || aapLinked) {
            val aap by AapClient.status.collectAsState()
            val earText = ear?.let { (a, b) ->
                fun t(v: Int) = when (v) { 0 -> "귀"; 1 -> "밖"; 2 -> "케이스"; else -> "?" }
                " · 착용: ${t(a)}/${t(b)}"
            } ?: if (aapLinked) " · 착용 정보 아직 없음" else ""
            Text(
                "직접 연결: $aap$earText",
                color = TextSub, fontSize = 12.sp,
                modifier = Modifier.fillMaxWidth(),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }

        if (aapLinked) NoiseControlCard()

        SwitchCard(onOpenBluetoothSettings)

        FindCard(
            connected = connected,
            playing = playing,
            leftInEar = s?.leftInEar == true,
            rightInEar = s?.rightInEar == true,
            onPlay = onPlay,
            onStop = onStopSound,
        )

        FindMyCard(state, now, connected, lastLocation, onOpenMap, diag)

        SettingsCard(keepRunning, onKeepRunningChange, batteryOptIgnored, onRequestBatteryOpt, leftBehindAlert, onLeftBehindAlertChange, swapSides, onSwapSidesChange)

        DiagCard(diag, batteryDiag, state, now)

        Text(
            "팁: 케이스를 열고 휴대폰 가까이 두면 배터리가 바로 떠요. 귀에 끼고 있을 때도 몇 초마다 갱신돼요. " +
                "배터리는 에어팟이 알려주는 10% 단위예요.",
            color = TextSub, fontSize = 12.sp, lineHeight = 17.sp,
        )
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun Card(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier
            .clip(RoundedCornerShape(26.dp))
            .background(CardBg)
            .padding(22.dp),
    ) { content() }
}

@Composable
private fun PodCard(label: String, value: Int?, charging: Boolean, inEar: Boolean, stale: Boolean, modifier: Modifier) {
    Card(modifier) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(130.dp), contentAlignment = Alignment.Center) {
                val color = if (stale) TextSub else levelColor(value)
                Canvas(Modifier.fillMaxSize()) {
                    val stroke = 12.dp.toPx()
                    val inset = stroke / 2
                    val arcSize = Size(size.width - stroke, size.height - stroke)
                    val topLeft = Offset(inset, inset)
                    drawArc(Track, 135f, 270f, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
                    if (value != null && value > 0) {
                        drawArc(color, 135f, 270f * value / 100f, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(value?.toString() ?: "--", color = if (stale) TextSub else TextMain, fontSize = 34.sp, fontWeight = FontWeight.Bold)
                    Text("%", color = TextSub, fontSize = 12.sp)
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(label, color = TextMain, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            when {
                stale -> Text(if (value == null) "신호 없음" else "이전 값", color = TextSub, fontSize = 14.sp)
                charging -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("⚡", color = Yellow, fontSize = 14.sp)
                    Spacer(Modifier.width(4.dp))
                    Text("충전 중", color = Green, fontSize = 14.sp)
                }
                inEar -> Text("귀에 착용 중", color = Blue, fontSize = 14.sp)
                value == null -> Text("신호 없음", color = TextSub, fontSize = 14.sp)
                else -> Text(" ", fontSize = 14.sp)
            }
        }
    }
}

@Composable
private fun CaseCard(value: Int?, isLive: Boolean, charging: Boolean) {
    Card(Modifier.fillMaxWidth()) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("케이스", color = TextMain, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                if (charging && isLive) {
                    Spacer(Modifier.width(6.dp))
                    Text("⚡", color = Yellow, fontSize = 14.sp)
                }
                if (value != null && !isLive) {
                    Spacer(Modifier.width(6.dp))
                    Text("(마지막 값)", color = TextSub, fontSize = 12.sp)
                }
                Spacer(Modifier.weight(1f))
                Text(value?.let { "$it%" } ?: "--", color = TextMain, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(14.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(Track),
            ) {
                if (value != null && value > 0) {
                    Box(
                        Modifier
                            .fillMaxWidth(value / 100f)
                            .height(10.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(if (isLive) levelColor(value) else TextSub),
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveLabel(state: PodsState, now: Long, connected: Boolean) {
    val s = state.status
    val (text, color) = when {
        state.aapActive -> "에어팟에 직접 연결됨 · 정확한 배터리" to Green
        connected -> "에어팟 연결됨 · 배터리 정보 받는 중…" to Orange
        s != null -> {
            val age = (now - s.timestampMs).coerceAtLeast(0) / 1000
            val ago = if (age < 60) "${age}초" else if (age < 3600) "${age / 60}분" else "${age / 3600}시간"
            "블루투스 연결이 끊겼어요 · $ago 전 값" to TextSub
        }
        else -> "블루투스에 연결된 에어팟이 없어요\n에어팟을 폰에 연결하면 배터리가 떠요" to TextSub
    }
    Text(text, color = color, fontSize = 14.sp, modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
}

@Composable
private fun FindCard(
    connected: Boolean,
    playing: FindSoundPlayer.Side?,
    leftInEar: Boolean,
    rightInEar: Boolean,
    onPlay: (FindSoundPlayer.Side) -> Unit,
    onStop: () -> Unit,
) {
    var confirm by remember { mutableStateOf<FindSoundPlayer.Side?>(null) }

    fun request(side: FindSoundPlayer.Side) {
        val wearing = when (side) {
            FindSoundPlayer.Side.BOTH -> leftInEar || rightInEar
            FindSoundPlayer.Side.LEFT -> leftInEar
            FindSoundPlayer.Side.RIGHT -> rightInEar
        }
        if (wearing) confirm = side else onPlay(side)
    }

    Card(Modifier.fillMaxWidth()) {
        Column {
            Text("에어팟 찾기", color = TextMain, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(
                "에어팟에서 큰 알람 소리를 냅니다. 한쪽만 잃어버렸다면 왼쪽·오른쪽을 골라 울리세요.",
                color = TextSub, fontSize = 14.sp, lineHeight = 20.sp,
            )
            Spacer(Modifier.height(16.dp))
            if (playing != null) {
                Button(
                    onClick = onStop,
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Red),
                ) {
                    val which = when (playing) {
                        FindSoundPlayer.Side.BOTH -> ""
                        FindSoundPlayer.Side.LEFT -> " (왼쪽)"
                        FindSoundPlayer.Side.RIGHT -> " (오른쪽)"
                    }
                    Text("■ 멈추기$which", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
            } else {
                Button(
                    onClick = { request(FindSoundPlayer.Side.BOTH) },
                    enabled = connected,
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Blue, disabledContainerColor = Blue.copy(alpha = 0.35f)),
                ) {
                    Text("🔊 소리 울리기", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SideButton("왼쪽만", connected && playing == null, Modifier.weight(1f)) { request(FindSoundPlayer.Side.LEFT) }
                SideButton("오른쪽만", connected && playing == null, Modifier.weight(1f)) { request(FindSoundPlayer.Side.RIGHT) }
            }
            Spacer(Modifier.height(14.dp))
            Text(
                if (connected) "소리를 내는 동안 미디어 볼륨이 최대로 올라가요. 멈추면 원래대로 돌아와요."
                else "지금은 연결 안 됨 — 연결된 상태에서만 울릴 수 있어요.",
                color = TextSub, fontSize = 13.sp,
            )
        }
    }

    confirm?.let { side ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("귀에 끼고 있나요?") },
            text = { Text("에어팟을 착용 중인 것으로 보여요. 아주 큰 소리가 나니 귀에서 뺀 다음 울리세요.") },
            confirmButton = {
                TextButton(onClick = { confirm = null; onPlay(side) }) { Text("그래도 울리기") }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("취소") } },
        )
    }
}

@Composable
private fun SideButton(text: String, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(48.dp),
        border = BorderStroke(1.5.dp, if (enabled) TextSub else Track),
    ) {
        Text(text, color = if (enabled) TextMain else TextSub, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SettingsCard(
    keepRunning: Boolean,
    onKeepRunningChange: (Boolean) -> Unit,
    batteryOptIgnored: Boolean,
    onRequestBatteryOpt: () -> Unit,
    leftBehindAlert: Boolean,
    onLeftBehindAlertChange: (Boolean) -> Unit,
    swapSides: Boolean,
    onSwapSidesChange: (Boolean) -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("알림창에 배터리 표시", color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Text("앱을 닫아도 알림창에서 배터리를 볼 수 있어요", color = TextSub, fontSize = 13.sp)
                }
                Switch(
                    checked = keepRunning,
                    onCheckedChange = onKeepRunningChange,
                    colors = SwitchDefaults.colors(checkedTrackColor = Green),
                )
            }
            Spacer(Modifier.height(14.dp))
            run {
                val ctx = androidx.compose.ui.platform.LocalContext.current
                val prefs = ctx.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE)
                var ear by remember { mutableStateOf(prefs.getBoolean(EarDetection.KEY_ENABLED, false)) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("자동 귀 감지", color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        Text("아이폰처럼 낀 쪽으로만 소리가 나오고, 빼면 멈췄다가 다시 끼면 이어서 재생 (직접 연결됐을 때 작동 · 실험)", color = TextSub, fontSize = 13.sp)
                    }
                    Switch(
                        checked = ear,
                        onCheckedChange = {
                            ear = it
                            prefs.edit().putBoolean(EarDetection.KEY_ENABLED, it).apply()
                            AapClient.setEarDetection(it)
                        },
                        colors = SwitchDefaults.colors(checkedTrackColor = Green),
                    )
                }
                if (ear) {
                    val linked by AapClient.linked.collectAsState()
                    val earState by AapClient.ear.collectAsState()
                    val last by EarDetection.lastAction.collectAsState()
                    fun t(v: Int) = when (v) { 0 -> "귀"; 1 -> "밖"; 2 -> "케이스"; else -> "?" }
                    val (msg, color) = when {
                        !linked -> "⚠ 지금은 에어팟과 직접 연결이 안 돼서 작동하지 않아요. 에어팟을 갤럭시에 연결한 채로 앱을 열어 두면 다시 시도해요." to Orange
                        earState == null -> "직접 연결됨 · 착용 정보를 기다리는 중… (에어팟을 한 번 뺐다 껴 보세요)" to Orange
                        else -> "✅ 작동 중 · 지금 착용: ${t(earState!!.first)} / ${t(earState!!.second)}" to Green
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(msg, color = color, fontSize = 13.sp, lineHeight = 18.sp)
                    last?.let { Text("마지막 동작: $it", color = TextSub, fontSize = 12.sp) }
                }

                // 한쪽 귀 모드
                Spacer(Modifier.height(14.dp))
                var oneEar by remember { mutableStateOf(prefs.getBoolean(OneEarRouter.KEY_ENABLED, false)) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("한쪽 귀 모드", color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "한쪽만 끼면 그쪽으로만 소리가 나와요 (전체 소리를 모노로). 뺀 쪽은 조용해지고, 한쪽을 빼도 음악이 멈추지 않아요. (직접 연결됐을 때 작동 · 실험)",
                            color = TextSub, fontSize = 13.sp,
                        )
                    }
                    Switch(
                        checked = oneEar,
                        onCheckedChange = {
                            oneEar = it
                            prefs.edit().putBoolean(OneEarRouter.KEY_ENABLED, it).apply()
                            OneEarRouter.refresh(ctx)
                        },
                        colors = SwitchDefaults.colors(checkedTrackColor = Green),
                    )
                }
                if (oneEar) {
                    val linked by AapClient.linked.collectAsState()
                    val earState by AapClient.ear.collectAsState()
                    val route by OneEarRouter.state.collectAsState()
                    val err by OneEarRouter.error.collectAsState()
                    val primaryLeft by OneEarRouter.primaryIsLeft.collectAsState()
                    val oneIn = earState?.let { (it.first == 0) != (it.second == 0) } == true
                    Spacer(Modifier.height(6.dp))
                    when {
                        !linked -> Text("⚠ 지금은 에어팟과 직접 연결이 안 돼서 작동하지 않아요.", color = Orange, fontSize = 13.sp, lineHeight = 18.sp)
                        route != null -> Text("✅ $route", color = Green, fontSize = 13.sp, lineHeight = 18.sp)
                        else -> Text("대기 중 · 한쪽만 끼면 바뀌어요", color = TextSub, fontSize = 13.sp)
                    }
                    err?.let { Text(it, color = Orange, fontSize = 12.sp, lineHeight = 17.sp) }
                    if (linked && oneIn) {
                        if (primaryLeft == null) {
                            Spacer(Modifier.height(6.dp))
                            Text("지금 귀에 낀 쪽이 어느 쪽인가요?", color = TextMain, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 6.dp)) {
                                SideButton("왼쪽", true, Modifier.weight(1f)) { OneEarRouter.teach(ctx, true) }
                                SideButton("오른쪽", true, Modifier.weight(1f)) { OneEarRouter.teach(ctx, false) }
                            }
                        } else {
                            TextButton(onClick = { OneEarRouter.flip(ctx) }) {
                                Text("소리가 뺀 쪽에서 나와요 (좌우 반대로)", color = Blue, fontSize = 13.sp)
                            }
                        }
                    } else if (linked && primaryLeft == null) {
                        Text("한쪽만 끼면 어느 쪽인지 물어볼게요 (한쪽을 케이스에 넣었다 빼면 자동으로 알아내요)", color = TextSub, fontSize = 12.sp, lineHeight = 17.sp)
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("왼쪽/오른쪽 바꾸기", color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Text("배터리 왼쪽·오른쪽이 반대로 보이면 켜세요", color = TextSub, fontSize = 13.sp)
                }
                Switch(
                    checked = swapSides,
                    onCheckedChange = onSwapSidesChange,
                    colors = SwitchDefaults.colors(checkedTrackColor = Green),
                )
            }
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("연결 끊기면 알림", color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Text("에어팟을 두고 가면 바로 알려줘요 (케이스에 넣을 때도 울릴 수 있어요)", color = TextSub, fontSize = 13.sp)
                }
                Switch(
                    checked = leftBehindAlert,
                    onCheckedChange = onLeftBehindAlertChange,
                    enabled = keepRunning,
                    colors = SwitchDefaults.colors(checkedTrackColor = Green),
                )
            }
            if (keepRunning && !batteryOptIgnored) {
                Spacer(Modifier.height(12.dp))
                Text(
                    "갤럭시는 배터리 절약을 위해 백그라운드 앱을 자주 멈춰요. 예외로 등록하면 알림이 끊기지 않아요.",
                    color = TextSub, fontSize = 13.sp, lineHeight = 18.sp,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = onRequestBatteryOpt, border = BorderStroke(1.dp, TextSub)) {
                    Text("배터리 최적화 예외 등록", color = TextMain)
                }
            }
        }
    }
}

@Composable
private fun NoticeCard(
    title: String,
    body: String,
    primary: Pair<String, () -> Unit>,
    secondary: Pair<String, () -> Unit>? = null,
) {
    Card(Modifier.fillMaxWidth()) {
        Column {
            Text(title, color = Orange, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(body, color = TextSub, fontSize = 14.sp, lineHeight = 20.sp)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = primary.second, colors = ButtonDefaults.buttonColors(containerColor = Blue)) {
                    Text(primary.first, color = Color.White)
                }
                secondary?.let { (label, action) ->
                    OutlinedButton(onClick = action, border = BorderStroke(1.dp, TextSub)) { Text(label, color = TextMain) }
                }
            }
        }
    }
}

@Composable
private fun DiagCard(diag: Diag, batteryDiag: String, state: PodsState, now: Long) {
    var open by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("진단 정보", color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                TextButton(onClick = { open = !open }) { Text(if (open) "접기" else "펼치기") }
            }
            if (open) {
                val aapStatus by AapClient.status.collectAsState()
                val ctx = androidx.compose.ui.platform.LocalContext.current
                val prefs = ctx.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE)
                var myModel by remember { mutableStateOf(prefs.getInt(BleScanner.KEY_MY_MODEL, -1)) }
                LaunchedEffect(now) { myModel = prefs.getInt(BleScanner.KEY_MY_MODEL, -1) }
                val myModelText = if (myModel == -1) "아직 모름 (케이스를 열어 폰에 바짝 대세요)"
                    else "${ProximityParser.modelName(myModel)} (%04X)".format(myModel)
                fun ago(t: Long) = if (t == 0L) "없음" else "${(now - t) / 1000}초 전"
                val lines = listOf(
                    "스캔: ${if (state.scanning) "켜짐" else "꺼짐"}${state.error?.let { " ($it)" } ?: ""}",
                    "애플 신호 수신: ${diag.appleCount}개 (마지막 ${ago(diag.lastAppleAt)})",
                    "에어팟 배터리 신호: ${diag.podCount}개 (마지막 ${ago(diag.lastPodAt)}, ${diag.lastPodRssi ?: "-"} dBm)",
                    "마지막 배터리 신호: ${diag.lastPodHex ?: "-"}",
                    "신호 종류: ${diag.typesText().ifEmpty { "-" }}",
                    "마지막 애플 신호: ${diag.lastAppleHex ?: "-"}",
                    "휴대폰 배터리 값: $batteryDiag",
                    "직접 연결(실험): $aapStatus",
                    "내 에어팟 모델: $myModelText",
                )
                Text(
                    lines.joinToString("\n"),
                    color = TextSub, fontSize = 12.sp, lineHeight = 17.sp,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                )
                Spacer(Modifier.height(6.dp))
                Text("문제가 있으면 아래 버튼으로 기록을 복사해서 채팅에 붙여 보내주세요.", color = TextSub, fontSize = 12.sp)
                val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
                var copied by remember { mutableStateOf(false) }
                OutlinedButton(
                    onClick = {
                        val text = buildString {
                            appendLine("[팟링크 진단]")
                            lines.forEach { appendLine(it) }
                            appendLine("현재 표시: ${state.status?.let { "L=${it.left} R=${it.right} C=${it.case} Lch=${it.leftCharging} Rch=${it.rightCharging} Lear=${it.leftInEar} Rear=${it.rightInEar} model=${"%04X".format(it.modelId)}" } ?: "-"}")
                            appendLine("최근 신호:")
                            append(PodRepository.rawLog(now))
                        }
                        clipboard.setText(androidx.compose.ui.text.AnnotatedString(text))
                        copied = true
                    },
                    border = BorderStroke(1.dp, TextSub),
                ) { Text(if (copied) "복사됨 ✓" else "📋 진단 기록 복사", color = TextMain) }
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = {
                        prefs.edit().remove(BleScanner.KEY_MY_MODEL).apply()
                        PodRepository.clear()
                        myModel = -1
                    },
                    border = BorderStroke(1.dp, TextSub),
                ) { Text("내 에어팟 다시 찾기", color = TextMain) }
                Text("다른 사람 에어팟이 잡히면 누르고, 내 케이스를 열어 폰에 바짝 대세요.", color = TextSub, fontSize = 12.sp)
            }
        }
    }
}

private fun agoText(ms: Long): String {
    val m = ms / 60_000
    return when {
        m < 1 -> "방금 전"
        m < 60 -> "${m}분 전"
        m < 60 * 24 -> "${m / 60}시간 전"
        else -> "${m / (60 * 24)}일 전"
    }
}

@Composable
private fun FindMyCard(
    state: PodsState,
    now: Long,
    connected: Boolean,
    last: SavedLocation?,
    onOpenMap: (SavedLocation, Boolean) -> Unit,
    diag: Diag,
) {
    Card(Modifier.fillMaxWidth()) {
        Column {
            Text("나의 찾기", color = TextMain, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(
                "에어팟과 마지막으로 함께 있던 곳, 연결이 끊긴 곳을 기억해 둬요.",
                color = TextSub, fontSize = 14.sp, lineHeight = 20.sp,
            )
            Spacer(Modifier.height(14.dp))

            // 1) 마지막 위치
            if (last == null) {
                Text("아직 저장된 위치가 없어요. 에어팟을 연결해 두면 자동으로 저장돼요.", color = TextSub, fontSize = 14.sp)
            } else {
                val wall = System.currentTimeMillis()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("📍", fontSize = 22.sp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(last.reason, color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            last.address ?: "%.5f, %.5f".format(last.lat, last.lon),
                            color = TextSub, fontSize = 13.sp, lineHeight = 18.sp,
                        )
                        Text(
                            "${agoText(wall - last.time)} · 오차 약 ${last.accuracy.toInt()}m",
                            color = TextSub, fontSize = 12.sp,
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    // 네이버 초록색
                    val naver = Color(0xFF03C75A)
                    Button(
                        onClick = { onOpenMap(last, false) },
                        modifier = Modifier.weight(1f).height(48.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = naver),
                    ) {
                        Text("네이버 지도", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    }
                    OutlinedButton(
                        onClick = { onOpenMap(last, true) },
                        modifier = Modifier.weight(1f).height(48.dp),
                        border = BorderStroke(1.5.dp, naver),
                    ) {
                        Text("🚶 길찾기", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = TextMain)
                    }
                }
            }

            // 2) 가까이 찾기 (신호 세기)
            Spacer(Modifier.height(18.dp))
            Text("가까이 찾기", color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            val s = state.status
            // 주변 에어팟 신호 세기 (배터리 신호 + '나의 찾기' 신호, 케이스가 닫혀 있어도 나옴)
            val fmFresh = diag.findMyRssi != null && now - diag.findMyAt < 5_000
            val fresh = false
            val rssi = if (fmFresh) diag.findMyRssi else null
            val (label, color) = when {
                rssi == null -> "신호 없음" to TextSub
                rssi >= -55 -> "바로 옆이에요!" to Green
                rssi >= -68 -> "아주 가까워요" to Green
                rssi >= -80 -> "가까워요" to Orange
                else -> "멀어요" to Red
            }
            Text(
                if (rssi == null) "케이스를 열어 두거나 귀에서 뺀 에어팟이 근처에 있으면 신호가 잡혀요. 휴대폰을 들고 움직여 보세요."
                else "휴대폰을 들고 천천히 움직이면서 막대가 길어지는 쪽으로 가세요.",
                color = TextSub, fontSize = 13.sp, lineHeight = 18.sp,
            )
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .weight(1f)
                        .height(14.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(Track),
                ) {
                    if (rssi != null) {
                        val frac = ((rssi + 100f) / 60f).coerceIn(0.05f, 1f)
                        Box(
                            Modifier
                                .fillMaxWidth(frac)
                                .height(14.dp)
                                .clip(RoundedCornerShape(7.dp))
                                .background(color),
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Text(label, color = color, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
            if (!fresh && fmFresh) {
                Spacer(Modifier.height(6.dp))
                Text("'나의 찾기' 신호로 찾는 중 (${diag.findMyRssi} dBm) · 주변에 다른 에어팟·에어태그가 있으면 섞일 수 있어요", color = TextSub, fontSize = 12.sp, lineHeight = 17.sp)
            }
            if (connected) {
                Spacer(Modifier.height(10.dp))
                Text("연결돼 있으면 위의 '소리 울리기'가 가장 빨라요.", color = TextSub, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun NoiseControlCard() {
    val mode by AapClient.noiseMode.collectAsState()
    Card(Modifier.fillMaxWidth()) {
        Column {
            Text("소음 제어", color = TextMain, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text("노이즈 캔슬링을 지원하는 에어팟에서만 작동해요.", color = TextSub, fontSize = 13.sp)
            Spacer(Modifier.height(12.dp))
            val modes = listOf(1 to "끔", 2 to "노이즈\n캔슬링", 3 to "주변음\n허용", 4 to "적응형")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                modes.forEach { (m, label) ->
                    val selected = mode == m
                    Box(
                        Modifier
                            .weight(1f)
                            .height(60.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (selected) Blue else Track)
                            .clickable { AapClient.setNoiseMode(m) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            label, color = if (selected) Color.White else TextMain,
                            fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center, lineHeight = 16.sp,
                        )
                    }
                }
            }
        }
    }
}

/** 다른 기기(아이패드 등)에 있는 에어팟을 갤럭시로 데려오기 (실험) */
@Composable
private fun SwitchCard(onOpenBluetoothSettings: () -> Unit) {
    val context = LocalContext.current
    val pods by produceState(emptyList<PodSwitcher.Pods>()) {
        while (true) {
            value = withContext(Dispatchers.IO) { PodSwitcher.list(context) }
            delay(2_000)
        }
    }
    val busy by PodSwitcher.busy.collectAsState()
    val result by PodSwitcher.result.collectAsState()
    if (pods.isEmpty()) return
    Card(Modifier.fillMaxWidth()) {
        Column {
            Text("에어팟 가져오기", color = TextMain, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(
                "아이패드 등 다른 기기에서 쓰던 에어팟을 갤럭시로 데려와요. 케이스를 열고 휴대폰 가까이에서 눌러 주세요. (실험)\n" +
                    "홈 화면에 '에어팟 가져오기' 위젯을 추가하면 가까운 에어팟을 한 번에 가져와요.",
                color = TextSub, fontSize = 13.sp, lineHeight = 18.sp,
            )
            Spacer(Modifier.height(8.dp))
            pods.forEach { p ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(p.name, color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (p.connected) "갤럭시에 연결됨" else "연결 안 됨",
                            color = if (p.connected) Green else TextSub, fontSize = 13.sp,
                        )
                    }
                    if (!p.connected) {
                        Button(
                            onClick = { PodSwitcher.pull(context, p.address) },
                            enabled = busy == null,
                            colors = ButtonDefaults.buttonColors(containerColor = Blue),
                        ) {
                            Text(if (busy == p.address) "가져오는 중…" else "갤럭시로", color = Color.White)
                        }
                    }
                }
            }
            if (pods.count { !it.connected } >= 2) {
                Spacer(Modifier.height(4.dp))
                Button(
                    onClick = { PodSwitcher.pullNearest(context) },
                    enabled = busy == null,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Blue),
                ) {
                    Text(if (busy == "nearest") "가까운 에어팟 찾는 중…" else "가까운 에어팟 자동으로 가져오기", color = Color.White)
                }
            }
            result?.let {
                Spacer(Modifier.height(6.dp))
                Text(it, color = if (it.startsWith("✅")) Green else Orange, fontSize = 13.sp, lineHeight = 18.sp)
            }
            TextButton(onClick = onOpenBluetoothSettings) { Text("블루투스 설정 열기", color = Blue) }
        }
    }
}
