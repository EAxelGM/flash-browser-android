package com.custom.galaxylifebrowser

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : AppCompatActivity() {

    private var webView: WebView? = null
    private lateinit var rootLayout: FrameLayout
    private lateinit var touchPad: View
    private lateinit var cursorView: TextView
    private lateinit var logText: TextView
    private lateinit var logScroll: ScrollView
    private val logs = StringBuilder()

    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    @Volatile
    private var cachedRuffleJs: String? = null
    @Volatile
    private var isDownloadingRuffle = false
    @Volatile
    private var ruffleVersionToken = 0

    private var mouseMode = true
    private var isDragging = false
    private var showDebug = false
    private var cursorX = 500f
    private var cursorY = 300f
    private var lastTouchX = 0f
    private var lastTouchY = 0f

    private val desktopUserAgent =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        try {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

            val root = FrameLayout(this).apply {
                setBackgroundColor(Color.BLACK)
            }
            rootLayout = root

            val wv = WebView(this).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    databaseEnabled = true
                    allowFileAccess = true
                    allowContentAccess = true
                    @Suppress("DEPRECATION")
                    allowFileAccessFromFileURLs = true
                    @Suppress("DEPRECATION")
                    allowUniversalAccessFromFileURLs = true
                    cacheMode = WebSettings.LOAD_DEFAULT
                    mediaPlaybackRequiresUserGesture = false
                    useWideViewPort = true
                    loadWithOverviewMode = true
                    setSupportZoom(true)
                    builtInZoomControls = true
                    displayZoomControls = false
                    mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                    userAgentString = desktopUserAgent
                }

                webChromeClient = object : WebChromeClient() {
                    override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                        if (view == null) {
                            callback?.onCustomViewHidden()
                            return
                        }
                        if (customView != null) {
                            exitFullscreenIfActive()
                        }
                        customView = view
                        customViewCallback = callback
                        (view.parent as? ViewGroup)?.removeView(view)

                        // Se inserta justo encima del WebView y debajo del trackpad/cursor/controles
                        val wvIndex = webView?.let { rootLayout.indexOfChild(it) } ?: -1
                        val insertIndex = if (wvIndex >= 0) wvIndex + 1 else 0
                        rootLayout.addView(
                            view,
                            insertIndex,
                            FrameLayout.LayoutParams(
                                FrameLayout.LayoutParams.MATCH_PARENT,
                                FrameLayout.LayoutParams.MATCH_PARENT
                            )
                        )
                        hideSystemBars()
                        appendLog("[FS] Entrando a pantalla completa")
                    }

                    override fun onHideCustomView() {
                        val view = customView
                        if (view != null) {
                            rootLayout.removeView(view)
                        }
                        customView = null
                        customViewCallback = null
                        hideSystemBars()
                        appendLog("[FS] Saliendo de pantalla completa")
                    }

                    override fun onConsoleMessage(cm: ConsoleMessage?): Boolean {
                        cm?.let {
                            val tag = it.messageLevel().name
                            val msg = it.message()
                            if (
                                tag == "ERROR" ||
                                tag == "WARNING" ||
                                msg.contains("ruffle", true) ||
                                msg.contains("wasm", true) ||
                                msg.contains("swf", true) ||
                                msg.contains("fullscreen", true)
                            ) {
                                appendLog("[$tag] $msg")
                            }
                        }
                        return super.onConsoleMessage(cm)
                    }
                }

                webViewClient = object : WebViewClient() {
                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                        super.onPageStarted(view, url, favicon)
                        appendLog("[NAV] Start: $url")
                        injectFlashSpoofAndRuffle()
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        appendLog("[NAV] Done: $url")
                        injectFlashSpoofAndRuffle()
                        forceRuffleScan()
                    }

                    override fun onReceivedError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        error: WebResourceError?
                    ) {
                        super.onReceivedError(view, request, error)
                        if (request?.url != null) {
                            appendLog("[NET_ERR] ${request.url} -> ${error?.description}")
                        }
                    }

                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): WebResourceResponse? {
                        val urlStr = request?.url?.toString() ?: return null
                        val method = request.method ?: "GET"

                        if (urlStr.contains("/__ruffle__/") || urlStr.contains("Star.swf")) {
                            val isRuffleAsset = urlStr.contains("/__ruffle__/")
                            val targetUrl = if (isRuffleAsset) {
                                val filePart = urlStr.substringAfter("/__ruffle__/").trimStart('/')
                                "https://cdn.jsdelivr.net/npm/@ruffle-rs/ruffle/$filePart"
                            } else {
                                urlStr
                            }
                            appendLog("[INTERCEPT] $method -> $targetUrl")

                            val corsHeaders = mapOf(
                                "Access-Control-Allow-Origin" to "*",
                                "Access-Control-Allow-Methods" to "GET, POST, OPTIONS",
                                "Access-Control-Allow-Headers" to "*",
                                "Cross-Origin-Resource-Policy" to "cross-origin"
                            )

                            if (method.equals("OPTIONS", ignoreCase = true)) {
                                return WebResourceResponse(
                                    "text/plain",
                                    "UTF-8",
                                    200,
                                    "OK",
                                    corsHeaders,
                                    ByteArrayInputStream(ByteArray(0))
                                )
                            }

                            return try {
                                val conn = URL(targetUrl).openConnection() as HttpURLConnection
                                conn.instanceFollowRedirects = true
                                conn.connectTimeout = 10000
                                conn.readTimeout = 20000
                                conn.setRequestProperty("User-Agent", desktopUserAgent)
                                conn.setRequestProperty("Accept", "*/*")

                                if (!isRuffleAsset) {
                                    request.requestHeaders?.forEach { (k, v) ->
                                        if (k.equals("Referer", true) || k.equals("Origin", true)) {
                                            conn.setRequestProperty(k, v)
                                        }
                                    }
                                    CookieManager.getInstance().getCookie(targetUrl)?.let { cookie ->
                                        conn.setRequestProperty("Cookie", cookie)
                                    }
                                }

                                val code = conn.responseCode
                                val mime = when {
                                    targetUrl.contains(".wasm") -> "application/wasm"
                                    targetUrl.contains(".js") -> "application/javascript"
                                    targetUrl.contains(".swf") -> "application/x-shockwave-flash"
                                    else -> conn.contentType?.substringBefore(";")?.trim()?.takeIf { it.isNotEmpty() } ?: "application/octet-stream"
                                }
                                val encoding = if (mime == "application/wasm" || mime == "application/x-shockwave-flash") {
                                    null
                                } else {
                                    "UTF-8"
                                }
                                val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: ByteArrayInputStream(ByteArray(0)))
                                appendLog("[INTERCEPT_OK] $code $mime -> $targetUrl")

                                WebResourceResponse(
                                    mime,
                                    encoding,
                                    code,
                                    conn.responseMessage?.takeIf { it.isNotBlank() } ?: "OK",
                                    corsHeaders,
                                    stream
                                )
                            } catch (e: Exception) {
                                appendLog("[INTERCEPT_ERR] ${e.message}")
                                null
                            }
                        }
                        return super.shouldInterceptRequest(view, request)
                    }
                }
            }
            webView = wv

            try {
                CookieManager.getInstance().apply {
                    setAcceptCookie(true)
                    setAcceptThirdPartyCookies(wv, true)
                }
            } catch (_: Exception) { }

            root.addView(wv)

            // Capa transparente para trackpad virtual tipo Puffin
            touchPad = View(this).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
                setBackgroundColor(Color.TRANSPARENT)
            }
            root.addView(touchPad)

            // Cursor visual en pantalla
            cursorView = TextView(this).apply {
                text = "↖"
                textSize = 18f
                setTextColor(Color.YELLOW)
                setShadowLayer(4f, 1f, 1f, Color.BLACK)
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                )
                x = cursorX
                y = cursorY
            }
            root.addView(cursorView)

            touchPad.setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        lastTouchX = event.x
                        lastTouchY = event.y
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.x - lastTouchX) * 1.35f
                        val dy = (event.y - lastTouchY) * 1.35f
                        lastTouchX = event.x
                        lastTouchY = event.y

                        val maxX = (root.width - 20).coerceAtLeast(1).toFloat()
                        val maxY = (root.height - 20).coerceAtLeast(1).toFloat()
                        cursorX = (cursorX + dx).coerceIn(0f, maxX)
                        cursorY = (cursorY + dy).coerceIn(0f, maxY)
                        cursorView.x = cursorX
                        cursorView.y = cursorY

                        dispatchJsMouse("mousemove", cursorX, cursorY)
                    }
                }
                true
            }

            // Consola de diagnóstico superpuesta (oculta por defecto)
            logText = TextView(this).apply {
                textSize = 9.5f
                setTextColor(Color.GREEN)
                setPadding(dp(8), dp(8), dp(8), dp(8))
                text = "=== DEBUG LOG ===\n"
            }
            logScroll = ScrollView(this).apply {
                setBackgroundColor(Color.parseColor("#CC000000"))
                visibility = View.GONE
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    dp(160),
                    Gravity.TOP
                ).apply {
                    setMargins(dp(6), dp(6), dp(96), 0)
                }
                addView(logText)
            }
            root.addView(logScroll)

            // Panel flotante compacto de controles (derecha)
            val controls = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.END
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                )
            }

            val controlsScroll = ScrollView(this).apply {
                isVerticalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.END or Gravity.CENTER_VERTICAL
                ).apply {
                    setMargins(0, dp(4), dp(6), dp(4))
                }
                addView(controls)
            }

            val btnMode = makeHudButton("Modo: Ratón")
            val btnClick = makeHudButton("CLIC")
            val btnDrag = makeHudButton("Arrastrar: OFF")
            val btnZoomIn = makeHudButton("Zoom +")
            val btnZoomOut = makeHudButton("Zoom -")
            val btnReload = makeHudButton("Recargar")
            val btnClearCache = makeHudButton("Limpiar caché")
            val btnClearAll = makeHudButton("Limpiar todo")
            val btnDebug = makeHudButton("Debug")

            btnMode.setOnClickListener {
                mouseMode = !mouseMode
                if (mouseMode) {
                    touchPad.visibility = View.VISIBLE
                    cursorView.visibility = View.VISIBLE
                    btnMode.text = "Modo: Ratón"
                } else {
                    touchPad.visibility = View.GONE
                    cursorView.visibility = View.GONE
                    btnMode.text = "Modo: Táctil"
                }
            }

            btnClick.setOnClickListener { dispatchJsClick(cursorX, cursorY) }

            btnDrag.setOnClickListener {
                isDragging = !isDragging
                if (isDragging) {
                    dispatchJsMouse("mousedown", cursorX, cursorY)
                    btnDrag.text = "Arrastrar: ON"
                } else {
                    dispatchJsMouse("mouseup", cursorX, cursorY)
                    btnDrag.text = "Arrastrar: OFF"
                }
            }

            btnZoomIn.setOnClickListener { dispatchJsWheel(-120, cursorX, cursorY) }
            btnZoomOut.setOnClickListener { dispatchJsWheel(120, cursorX, cursorY) }
            btnReload.setOnClickListener {
                exitFullscreenIfActive()
                webView?.reload()
            }
            btnClearCache.setOnClickListener { clearWebCacheOnly() }
            btnClearAll.setOnClickListener { clearAllDataAndCookies() }

            btnDebug.setOnClickListener {
                showDebug = !showDebug
                logScroll.visibility = if (showDebug) View.VISIBLE else View.GONE
                if (showDebug) {
                    forceRuffleScan()
                }
            }

            controls.addView(btnMode)
            controls.addView(btnClick)
            controls.addView(btnDrag)
            controls.addView(btnZoomIn)
            controls.addView(btnZoomOut)
            controls.addView(btnReload)
            controls.addView(btnClearCache)
            controls.addView(btnClearAll)
            controls.addView(btnDebug)
            root.addView(controlsScroll)

            setContentView(root)
            hideSystemBars()
            wv.loadUrl("https://galaxylifegame.net")

        } catch (e: Throwable) {
            val errorText = TextView(this).apply {
                setBackgroundColor(Color.BLACK)
                setTextColor(Color.RED)
                setPadding(32, 32, 32, 32)
                text = "Error al iniciar la app:\n\n${e::class.java.simpleName}: ${e.message}"
            }
            setContentView(errorText)
        }
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }

    private fun exitFullscreenIfActive(): Boolean {
        val view = customView
        val callback = customViewCallback
        if (view != null) {
            customView = null
            customViewCallback = null
            rootLayout.removeView(view)
            try {
                callback?.onCustomViewHidden()
            } catch (_: Exception) { }
            hideSystemBars()
            appendLog("[FS] Cerrado")
            return true
        }
        return false
    }

    private fun clearWebCacheOnly() {
        exitFullscreenIfActive()
        ruffleVersionToken++
        cachedRuffleJs = null
        isDownloadingRuffle = false
        webView?.clearCache(true)
        appendLog("[CACHE] Caché y copia de Ruffle limpiados (sesión conservada)")
        webView?.reload()
    }

    private fun clearAllDataAndCookies() {
        exitFullscreenIfActive()
        ruffleVersionToken++
        cachedRuffleJs = null
        isDownloadingRuffle = false
        val wv = webView
        wv?.stopLoading()
        wv?.clearCache(true)
        wv?.clearHistory()
        wv?.clearFormData()
        try {
            WebStorage.getInstance().deleteAllData()
        } catch (_: Exception) { }
        try {
            val cm = CookieManager.getInstance()
            cm.removeAllCookies {
                try {
                    cm.flush()
                } catch (_: Exception) { }
                runOnUiThread {
                    appendLog("[CACHE] Caché, cookies y datos limpiados")
                    wv?.loadUrl("https://galaxylifegame.net")
                }
            }
        } catch (e: Exception) {
            appendLog("[CACHE_ERR] ${e.message}")
            wv?.loadUrl("https://galaxylifegame.net")
        }
    }

    private fun appendLog(msg: String) {
        runOnUiThread {
            if (logs.length > 6000) logs.clear()
            logs.append(msg).append("\n")
            logText.text = logs.toString()
            logScroll.post { logScroll.fullScroll(View.FOCUS_DOWN) }
        }
    }

    private fun makeHudButton(label: String): Button {
        return Button(this).apply {
            text = label
            textSize = 9.5f
            setTextColor(Color.WHITE)
            isAllCaps = false
            includeFontPadding = false
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#B31A1D24"))
                cornerRadius = dp(6).toFloat()
                setStroke(dp(1).coerceAtLeast(1), Color.parseColor("#66FFFFFF"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(0, dp(2), 0, dp(2))
            }
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
    }

    private fun toCssCoords(rawX: Float, rawY: Float): Pair<Float, Float> {
        val density = resources.displayMetrics.density
        return Pair(rawX / density, rawY / density)
    }

    private fun dispatchJsMouse(type: String, rawX: Float, rawY: Float) {
        val (x, y) = toCssCoords(rawX, rawY)
        val buttons = if (isDragging || type == "mousedown") 1 else 0
        val pointerType = when (type) {
            "mousemove" -> "pointermove"
            "mousedown" -> "pointerdown"
            else -> "pointerup"
        }
        val js = """
            (function(){
                var el = document.elementFromPoint($x, $y) || document.body;
                if (el && el.shadowRoot) {
                    var inner = el.shadowRoot.elementFromPoint($x, $y);
                    if (inner) el = inner;
                }
                if (!el) return;
                var opts = {bubbles:true, cancelable:true, view:window, clientX:$x, clientY:$y, button:0, buttons:$buttons};
                el.dispatchEvent(new PointerEvent('$pointerType', opts));
                el.dispatchEvent(new MouseEvent('$type', opts));
            })();
        """.trimIndent()
        webView?.evaluateJavascript(js, null)
    }

    private fun dispatchJsClick(rawX: Float, rawY: Float) {
        val (x, y) = toCssCoords(rawX, rawY)
        val js = """
            (function(){
                var el = document.elementFromPoint($x, $y) || document.body;
                if (el && el.shadowRoot) {
                    var inner = el.shadowRoot.elementFromPoint($x, $y);
                    if (inner) el = inner;
                }
                if (!el) return;
                var downOpts = {bubbles:true, cancelable:true, view:window, clientX:$x, clientY:$y, button:0, buttons:1};
                var upOpts = {bubbles:true, cancelable:true, view:window, clientX:$x, clientY:$y, button:0, buttons:0};
                el.dispatchEvent(new PointerEvent('pointermove', upOpts));
                el.dispatchEvent(new MouseEvent('mousemove', upOpts));
                el.dispatchEvent(new PointerEvent('pointerdown', downOpts));
                el.dispatchEvent(new MouseEvent('mousedown', downOpts));
                setTimeout(function(){
                    el.dispatchEvent(new PointerEvent('pointerup', upOpts));
                    el.dispatchEvent(new MouseEvent('mouseup', upOpts));
                    el.dispatchEvent(new MouseEvent('click', upOpts));
                }, 45);
            })();
        """.trimIndent()
        webView?.evaluateJavascript(js, null)
    }

    private fun dispatchJsWheel(deltaY: Int, rawX: Float, rawY: Float) {
        val (x, y) = toCssCoords(rawX, rawY)
        val js = """
            (function(){
                var el = document.elementFromPoint($x, $y) || document.body;
                if (el && el.shadowRoot) {
                    var inner = el.shadowRoot.elementFromPoint($x, $y);
                    if (inner) el = inner;
                }
                if (!el) return;
                el.dispatchEvent(new WheelEvent('wheel', {
                    bubbles:true, cancelable:true, view:window,
                    clientX:$x, clientY:$y, deltaY:$deltaY, deltaMode:0
                }));
            })();
        """.trimIndent()
        webView?.evaluateJavascript(js, null)
    }

    private fun injectFlashSpoofAndRuffle() {
        val spoofJs = """
            (function(){
                try {
                    window.RufflePlayer = window.RufflePlayer || {};
                    window.RufflePlayer.config = {
                        publicPath: "https://galaxylifegame.net/__ruffle__/",
                        autoplay: "on",
                        unmuteOverlay: "hidden",
                        quality: "medium",
                        letterbox: "on",
                        polyfills: true,
                        allowScriptAccess: true,
                        allowFullscreen: true,
                        openUrlMode: "allow"
                    };

                    if (!navigator.mimeTypes || !navigator.mimeTypes['application/x-shockwave-flash']) {
                        const fakeMime = {
                            type: 'application/x-shockwave-flash',
                            suffixes: 'swf',
                            description: 'Shockwave Flash'
                        };
                        const fakePlugin = {
                            name: 'Shockwave Flash',
                            filename: 'pepflashplayer.dll',
                            description: 'Shockwave Flash 32.0 r0',
                            length: 1,
                            0: fakeMime,
                            item: function(i) { return i === 0 ? fakeMime : null; },
                            namedItem: function(n) { return n === 'application/x-shockwave-flash' ? fakeMime : null; }
                        };
                        fakeMime.enabledPlugin = fakePlugin;

                        const pluginsArr = [fakePlugin];
                        pluginsArr['Shockwave Flash'] = fakePlugin;
                        pluginsArr.item = function(i) { return i === 0 ? fakePlugin : null; };
                        pluginsArr.namedItem = function(n) { return n === 'application/x-shockwave-flash' ? fakePlugin : null; };
                        pluginsArr.refresh = function() {};

                        const mimesArr = [fakeMime];
                        mimesArr['application/x-shockwave-flash'] = fakeMime;
                        mimesArr.item = function(i) { return i === 0 ? fakeMime : null; };
                        mimesArr.namedItem = function(n) { return n === 'application/x-shockwave-flash' ? fakeMime : null; };

                        Object.defineProperty(navigator, 'plugins', {
                            get: () => pluginsArr,
                            configurable: true
                        });
                        Object.defineProperty(navigator, 'mimeTypes', {
                            get: () => mimesArr,
                            configurable: true
                        });
                    }
                } catch(e) { console.error('Spoof error: ' + e); }
            })();
        """.trimIndent()

        webView?.evaluateJavascript(spoofJs, null)

        val readyJs = cachedRuffleJs
        if (readyJs != null) {
            evalRufflePayload(readyJs)
            return
        }

        if (isDownloadingRuffle) return
        isDownloadingRuffle = true
        val token = ruffleVersionToken

        Thread {
            try {
                val ruffleCode = URL("https://cdn.jsdelivr.net/npm/@ruffle-rs/ruffle/ruffle.js").readText()
                if (token == ruffleVersionToken) {
                    cachedRuffleJs = ruffleCode
                    isDownloadingRuffle = false
                    runOnUiThread { evalRufflePayload(ruffleCode) }
                }
            } catch (e: Exception) {
                if (token == ruffleVersionToken) {
                    isDownloadingRuffle = false
                }
                appendLog("[RUFFLE_DL_ERR] ${e.message}")
            }
        }.start()
    }

    private fun evalRufflePayload(ruffleCode: String) {
        val initJs = """
            if (!window.__ruffleInjected) {
                window.__ruffleInjected = true;
                window.RufflePlayer = window.RufflePlayer || {};
                window.RufflePlayer.config = {
                    publicPath: "https://galaxylifegame.net/__ruffle__/",
                    autoplay: "on",
                    unmuteOverlay: "hidden",
                    quality: "medium",
                    letterbox: "on",
                    polyfills: true,
                    allowScriptAccess: true,
                    allowFullscreen: true,
                    openUrlMode: "allow"
                };
                try {
                    document.querySelectorAll('object, embed').forEach(function(el) {
                        el.setAttribute('allowfullscreen', 'true');
                    });
                } catch(_) {}
                $ruffleCode
                console.warn('Ruffle inyectado directo OK (publicPath self)');

                setTimeout(function() {
                    try {
                        var already = document.querySelector('ruffle-object, ruffle-embed, ruffle-player');
                        var obj = document.querySelector('object, embed');
                        var onGamePage = window.location.pathname.indexOf('/game') !== -1;

                        if (!already && (obj || onGamePage) && window.RufflePlayer && window.RufflePlayer.newest) {
                            var swfUrl = 'https://cdn.galaxylifegame.net/Star.swf';
                            var loadOpts = { url: swfUrl, allowFullscreen: true };

                            if (obj) {
                                var attrUrl = obj.getAttribute('data') || obj.getAttribute('src');
                                if (attrUrl) loadOpts.url = attrUrl;

                                var params = obj.querySelectorAll('param');
                                params.forEach(function(p) {
                                    var name = (p.getAttribute('name') || '').toLowerCase();
                                    var val = p.getAttribute('value') || '';
                                    if (name === 'movie' && val) loadOpts.url = val;
                                    if (name === 'flashvars' && val) loadOpts.parameters = val;
                                    if (name === 'base' && val) loadOpts.base = val;
                                });
                            }

                            var ruffle = window.RufflePlayer.newest();
                            var player = ruffle.createPlayer();
                            player.style.width = '100%';
                            player.style.height = '100%';

                            if (obj && obj.parentNode) {
                                obj.parentNode.replaceChild(player, obj);
                            } else {
                                player.style.position = 'fixed';
                                player.style.top = '0';
                                player.style.left = '0';
                                player.style.zIndex = '5';
                                document.body.appendChild(player);
                            }

                            player.load(loadOpts);
                            console.warn('Forzado Ruffle OK url=' + loadOpts.url + ' hasFlashvars=' + !!loadOpts.parameters);
                        } else {
                            console.warn('Sin fallback: already=' + !!already + ' obj=' + !!obj + ' onGamePage=' + onGamePage);
                        }
                    } catch(e) {
                        console.error('Force load err: ' + e);
                    }
                }, 2500);
            }
        """.trimIndent()
        webView?.evaluateJavascript(initJs, null)
    }

    private fun forceRuffleScan() {
        val js = """
            (function(){
                var objs = document.querySelectorAll('object, embed, ruffle-object, ruffle-embed, ruffle-player, iframe');
                console.warn('SWF/Container count: ' + objs.length + ' fsEnabled=' + document.fullscreenEnabled);
                objs.forEach(function(el, i) {
                    var info = el.tagName + ' src=' + (el.src || el.data || '') + ' allowFS=' + el.getAttribute('allowfullscreen');
                    console.warn('[' + i + '] ' + info);
                });
            })();
        """.trimIndent()
        webView?.evaluateJavascript(js, null)
    }

    private fun hideSystemBars() {
        try {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            window.decorView.post {
                try {
                    WindowInsetsControllerCompat(window, window.decorView).apply {
                        hide(WindowInsetsCompat.Type.systemBars())
                        systemBarsBehavior =
                            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    }
                } catch (_: Exception) { }
            }
        } catch (_: Exception) { }
    }

    override fun onBackPressed() {
        if (exitFullscreenIfActive()) return
        val wv = webView
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            super.onBackPressed()
        }
    }
}
