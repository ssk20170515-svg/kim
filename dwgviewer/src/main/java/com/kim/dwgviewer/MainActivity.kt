package com.kim.dwgviewer

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.IntentCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.WebViewAssetLoader
import org.json.JSONObject
import java.io.FileInputStream
import java.util.concurrent.Executors

/**
 * 도면 뷰어 화면. 실제 그리기는 assets/viewer 의 웹 페이지(LibreDWG WebAssembly)가 하고,
 * 이 액티비티는 파일 열기(파일 선택기, 다른 앱에서 "열기"/"공유")와 최근 파일만 담당한다.
 */
class MainActivity : ComponentActivity() {

    private lateinit var root: FrameLayout
    private var webView: WebView? = null
    private lateinit var recent: RecentFiles
    private val io = Executors.newSingleThreadExecutor()

    private var pageReady = false
    private var pendingJs: String? = null
    private var darkTheme = true

    private val assetLoader by lazy {
        WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .addPathHandler("/file/", WebViewAssetLoader.PathHandler { path -> serveFile(path) })
            .build()
    }

    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) openUri(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        recent = RecentFiles(this)
        darkTheme = getSharedPreferences("ui", MODE_PRIVATE).getBoolean("dark", true)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        root = FrameLayout(this)
        // 상태바/내비게이션바 영역만큼 안쪽으로 (웹 페이지가 시스템 바 밑에 깔리지 않게)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }
        setContentView(root)
        applySystemBars()

        if ((applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            WebView.setWebContentsDebuggingEnabled(true)
        }
        createWebView()

        onBackPressedDispatcher.addCallback(this) {
            val wv = webView
            if (wv == null || !pageReady) {
                finish()
                return@addCallback
            }
            wv.evaluateJavascript("(window.dwgViewer && window.dwgViewer.handleBack()) === true") { result ->
                if (result != "true") finish()
            }
        }

        if (savedInstanceState == null) handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onDestroy() {
        webView?.let {
            root.removeView(it)
            it.destroy()
        }
        webView = null
        io.shutdown()
        super.onDestroy()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView() {
        pageReady = false
        val wv = WebView(this)
        wv.setBackgroundColor(if (darkTheme) Color.BLACK else Color.WHITE)
        with(wv.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            textZoom = 100
        }
        wv.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                assetLoader.shouldInterceptRequest(request.url)

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url
                if (url.host == WebViewAssetLoader.DEFAULT_DOMAIN) return false
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, url))
                } catch (_: ActivityNotFoundException) {
                    // 열 앱이 없음
                }
                return true
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                // 아주 큰 도면에서 메모리가 모자라 웹 화면이 죽은 경우: 새로 만들고 안내
                Log.w(TAG, "WebView renderer gone (crash=${detail.didCrash()})")
                root.removeView(view)
                view.destroy()
                if (webView === view) webView = null
                createWebView()
                runJs("window.dwgViewer && window.dwgViewer.showError(${q("메모리가 부족해서 도면을 열지 못했어요.\n도면이 너무 크거나 휴대폰 메모리가 부족합니다.")})")
                return true
            }
        }
        wv.addJavascriptInterface(Bridge(), "Android")
        root.addView(wv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        webView = wv
        wv.loadUrl(START_URL)
    }

    // ---- 파일 열기 ---------------------------------------------------------

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        val uri: Uri? = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            else -> null
        }
        if (uri != null) openUri(uri)
    }

    private fun openUri(uri: Uri) {
        runJs("window.dwgViewer && window.dwgViewer.setLoading(${q("파일 가져오는 중…")})")
        io.execute {
            try {
                val entry = recent.importFile(uri)
                runOnUiThread { openEntry(entry) }
            } catch (e: Exception) {
                Log.w(TAG, "open failed: $uri", e)
                val msg = when (e) {
                    is SecurityException -> "이 파일을 읽을 권한이 없어요. 파일을 다시 선택해 주세요."
                    else -> e.message?.takeIf { it.isNotBlank() } ?: "파일을 열 수 없어요."
                }
                runOnUiThread { runJs("window.dwgViewer && window.dwgViewer.showError(${q(msg)})") }
            }
        }
    }

    private fun openEntry(entry: RecentFiles.Entry) {
        val url = "https://${WebViewAssetLoader.DEFAULT_DOMAIN}/file/${Uri.encode(entry.id)}"
        runJs("window.dwgViewer && window.dwgViewer.openUrl(${q(url)}, ${q(entry.name)})")
    }

    private fun serveFile(path: String): WebResourceResponse? {
        // path 는 이미 디코딩된 값 (WebViewAssetLoader 가 Uri.getPath() 로 넘김)
        val f = recent.file(path) ?: return null
        return WebResourceResponse("application/octet-stream", null, FileInputStream(f))
    }

    // ---- 웹 페이지와 주고받기 ----------------------------------------------

    /** 페이지가 준비되기 전이면 준비된 뒤에 실행 (마지막 것 하나만 기억) */
    private fun runJs(code: String) {
        val wv = webView
        if (wv != null && pageReady) wv.evaluateJavascript(code, null)
        else pendingJs = if (pendingJs == null) code else "$pendingJs;$code"
    }

    private fun q(s: String): String = JSONObject.quote(s)

    private fun applySystemBars() {
        root.setBackgroundColor(if (darkTheme) PANEL_DARK else Color.WHITE)
        val ctl = WindowCompat.getInsetsController(window, root)
        ctl.isAppearanceLightStatusBars = !darkTheme
        ctl.isAppearanceLightNavigationBars = !darkTheme
    }

    /** 자바스크립트에서 window.Android.xxx() 로 부르는 함수들 (백그라운드 스레드에서 불림) */
    inner class Bridge {
        @android.webkit.JavascriptInterface
        fun ready() {
            runOnUiThread {
                pageReady = true
                pendingJs?.let { code ->
                    pendingJs = null
                    webView?.evaluateJavascript(code, null)
                }
            }
        }

        @android.webkit.JavascriptInterface
        fun openFile() {
            runOnUiThread {
                try {
                    pickFile.launch(arrayOf("*/*"))
                } catch (_: ActivityNotFoundException) {
                    runJs("window.dwgViewer && window.dwgViewer.showError(${q("파일 선택 앱을 찾을 수 없어요.")})")
                }
            }
        }

        @android.webkit.JavascriptInterface
        fun getRecent(): String = recent.toJson()

        @android.webkit.JavascriptInterface
        fun openRecent(id: String) {
            io.execute {
                val e = recent.touch(id)
                runOnUiThread {
                    if (e != null) openEntry(e)
                    else runJs("window.dwgViewer && window.dwgViewer.showError(${q("이 파일은 더 이상 없어요.")});window.dwgViewer.showRecent()")
                }
            }
        }

        @android.webkit.JavascriptInterface
        fun setDarkTheme(dark: Boolean) {
            runOnUiThread {
                darkTheme = dark
                getSharedPreferences("ui", MODE_PRIVATE).edit().putBoolean("dark", dark).apply()
                webView?.setBackgroundColor(if (dark) Color.BLACK else Color.WHITE)
                applySystemBars()
            }
        }
    }

    companion object {
        private const val TAG = "DwgViewer"
        private const val START_URL = "https://${WebViewAssetLoader.DEFAULT_DOMAIN}/assets/viewer/index.html"
        private val PANEL_DARK = Color.rgb(0x1C, 0x1F, 0x26)
    }
}
