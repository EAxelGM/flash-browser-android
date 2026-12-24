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

    private var customFullscreenView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    @Volatile
    private var cachedRuffleJs: String? = null
    @Volatile
    private var isDownloadingRuffle = false

    private var mouseMode = true
    private var isDragging = false
    private var showDebug = false
    private var controlsVisible = true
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

                    override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                        if (view == null) {
                            callback?.onCustomViewHidden()
                            return
                        }
                        if (customFullscreenView != null) {
                            callback?.onCustomViewHidden()
                            return
                        }
                        customFullscreenView = view
                        customViewCallback = callback
                        try {
                            val insertIndex = (rootLayout.indexOfChild(this@apply) + 1)
                                .coerceAtMost(rootLayout.childCount)
                            rootLayout.addView(
                                view,
                                insertIndex,
                                FrameLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                            )
                            hideSystemBars()
                            appendLog("[FS] onShowCustomView")
                        } catch (e: Exception) {
                            appendLog("[FS_ERR] ${e.message}")
                        }
                    }

                    override fun onHideCustomView() {
                        hideCustomFullscreenView()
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
                textSize = 22f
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
                textSize = 10f
                setTextColor(Color.GREEN)
                setPadding(16, 16, 16, 16)
                text = "=== DEBUG LOG ===\n"
            }
            logScroll = ScrollView(this).apply {
                setBackgroundColor(Color.parseColor("#CC000000"))
                visibility = View.GONE
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    420,
                    Gravity.TOP
                ).apply {
                    setMargins(12, 12, dp(110), 0)
                }
                addView(logText)
            }
            root.addView(logScroll)

            // Contenedor principal del panel flotante (derecha)
            val hudWrapper = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.END
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.END or Gravity.CENTER_VERTICAL
                ).apply {
                    setMargins(0, 0, dp(8), 0)
                }
            }

            // Botón para ocultar / mostrar todos los controles
            val btnToggleHud = makeHudButton("Ocultar").apply {
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#CC263238"))
                    cornerRadius = 18f
                    setStroke(2, Color.parseColor("#99FFFFFF"))
                }
            }

            // Sub-panel con los botones que se pueden esconder
            val buttonsContainer = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.END
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }

            val btnMode = makeHudButton("Modo: Ratón")
            val btnClick = makeHudButton("CLIC")
            val btnDrag = makeHudButton("Arrastrar: OFF")
            val btnZoomIn = makeHudButton("Zoom +")
            val btnZoomOut = makeHudButton("Zoom -")
            val btnReload = makeHudButton("Recargar")
            val btnDebug = makeHudButton("Debug")

            btnToggleHud.setOnClickListener {
                controlsVisible = !controlsVisible
                if (controlsVisible) {
                    buttonsContainer.visibility = View.VISIBLE
                    btnToggleHud.text = "Ocultar"
                    btnToggleHud.textSize = 11f
                    btnToggleHud.alpha = 1f
                    btnToggleHud.setPadding(dp(10), dp(5), dp(10), dp(5))
                    (hudWrapper.layoutParams as FrameLayout.LayoutParams).setMargins(0, 0, dp(8), 0)
                } else {
                    buttonsContainer.visibility = View.GONE
                    btnToggleHud.text = "☰"
                    btnToggleHud.textSize = 15f
                    btnToggleHud.alpha = 0.55f
                    btnToggleHud.setPadding(dp(10), dp(8), dp(10), dp(8))
                    (hudWrapper.layoutParams as FrameLayout.LayoutParams).setMargins(0, 0, dp(4), 0)
                }
                hudWrapper.requestLayout()
            }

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
            btnReload.setOnClickListener { webView?.reload() }

            btnDebug.setOnClickListener {
                showDebug = !showDebug
                logScroll.visibility = if (showDebug) View.VISIBLE else View.GONE
                if (showDebug) {
                    forceRuffleScan()
                }
            }

            buttonsContainer.addView(btnMode)
            buttonsContainer.addView(btnClick)
            buttonsContainer.addView(btnDrag)
            buttonsContainer.addView(btnZoomIn)
            buttonsContainer.addView(btnZoomOut)
            buttonsContainer.addView(btnReload)
            buttonsContainer.addView(btnDebug)

            hudWrapper.addView(btnToggleHud)
            hudWrapper.addView(buttonsContainer)
            root.addView(hudWrapper)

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

    private fun hideCustomFullscreenView() {
        try {
            customFullscreenView?.let { fsView ->
                rootLayout.removeView(fsView)
            }
            customFullscreenView = null
            customViewCallback?.onCustomViewHidden()
            customViewCallback = null
            hideSystemBars()
            appendLog("[FS] onHideCustomView")
        } catch (e: Exception) {
            appendLog("[FS_HIDE_ERR] ${e.message}")
        }
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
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
            textSize = 11f
            setTextColor(Color.WHITE)
            isAllCaps = false
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#B31A1D24"))
                cornerRadius = 18f
                setStroke(2, Color.parseColor("#66FFFFFF"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(0, dp(3), 0, dp(3))
            }
            setPadding(dp(10), dp(5), dp(10), dp(5))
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
                        openUrlMode: "allow"
                    };

                    // Polyfill de pantalla completa dentro del WebView:
                    // evita que WebView/Chrome bloqueen requestFullscreen por clic sintético o falta de soporte
                    if (!window.__fsPolyfillInstalled) {
                        window.__fsPolyfillInstalled = true;
                        var __fsInner = null;
                        var __fsHost = null;
                        var __fsPrevCss = '';
                        var __fsPrevBodyOverflow = '';

                        function __getFsHost(el) {
                            try {
                                var root = el && el.getRootNode ? el.getRootNode() : null;
                                if (root && typeof ShadowRoot !== 'undefined' && root instanceof ShadowRoot && root.host) {
                                    return root.host;
                                }
                            } catch (e) {}
                            return el;
                        }

                        function __fireFsEvents(innerEl, hostEl) {
                            try {
                                if (innerEl && innerEl.dispatchEvent) {
                                    innerEl.dispatchEvent(new Event('fullscreenchange', { bubbles: false }));
                                    innerEl.dispatchEvent(new Event('webkitfullscreenchange', { bubbles: false }));
                                }
                                if (hostEl && hostEl !== innerEl && hostEl.dispatchEvent) {
                                    hostEl.dispatchEvent(new Event('fullscreenchange', { bubbles: false }));
                                    hostEl.dispatchEvent(new Event('webkitfullscreenchange', { bubbles: false }));
                                }
                                document.dispatchEvent(new Event('fullscreenchange', { bubbles: true }));
                                document.dispatchEvent(new Event('webkitfullscreenchange', { bubbles: true }));
                            } catch (e) {}
                            try {
                                window.dispatchEvent(new Event('resize'));
                                setTimeout(function() {
                                    try { window.dispatchEvent(new Event('resize')); } catch (e) {}
                                }, 120);
                            } catch (e) {}
                        }

                        function __exitPseudoFs() {
                            try {
                                var prevInner = __fsInner;
                                var prevHost = __fsHost;
                                if (prevHost && prevHost.style) {
                                    prevHost.style.cssText = __fsPrevCss;
                                }
                                if (document.body) {
                                    document.body.style.overflow = __fsPrevBodyOverflow;
                                }
                                __fsInner = null;
                                __fsHost = null;
                                __fsPrevCss = '';
                                if (prevHost) {
                                    console.warn('Fullscreen OFF');
                                    __fireFsEvents(prevInner, prevHost);
                                }
                            } catch (e) {
                                console.error('FS exit err: ' + e);
                            }
                            return Promise.resolve();
                        }

                        function __enterPseudoFs(el) {
                            try {
                                var host = __getFsHost(el);
                                if (!host || !host.style) return Promise.resolve();
                                if (__fsHost && __fsHost !== host) {
                                    __exitPseudoFs();
                                }
                                if (!__fsHost) {
                                    __fsPrevCss = host.style.cssText || '';
                                    __fsPrevBodyOverflow = document.body ? (document.body.style.overflow || '') : '';
                                }
                                __fsInner = el;
                                __fsHost = host;
                                host.style.setProperty('position', 'fixed', 'important');
                                host.style.setProperty('top', '0', 'important');
                                host.style.setProperty('left', '0', 'important');
                                host.style.setProperty('right', '0', 'important');
                                host.style.setProperty('bottom', '0', 'important');
                                host.style.setProperty('width', '100%', 'important');
                                host.style.setProperty('height', '100%', 'important');
                                host.style.setProperty('max-width', 'none', 'important');
                                host.style.setProperty('max-height', 'none', 'important');
                                host.style.setProperty('margin', '0', 'important');
                                host.style.setProperty('padding', '0', 'important');
                                host.style.setProperty('z-index', '999999', 'important');
                                host.style.setProperty('background', '#000', 'important');
                                if (document.body) {
                                    document.body.style.setProperty('overflow', 'hidden', 'important');
                                }
                                console.warn('Fullscreen ON: ' + (host.tagName || 'el'));
                                __fireFsEvents(el, host);
                            } catch (e) {
                                console.error('FS enter err: ' + e);
                            }
                            return Promise.resolve();
                        }

                        var fsEnterMethods = [
                            'requestFullscreen',
                            'webkitRequestFullscreen',
                            'webkitRequestFullScreen',
                            'mozRequestFullScreen',
                            'msRequestFullscreen'
                        ];
                        fsEnterMethods.forEach(function(fnName) {
                            try {
                                Element.prototype[fnName] = function() {
                                    return __enterPseudoFs(this);
                                };
                            } catch (e) {}
                        });

                        var fsExitMethods = [
                            'exitFullscreen',
                            'webkitExitFullscreen',
                            'webkitCancelFullScreen',
                            'mozCancelFullScreen',
                            'msExitFullscreen'
                        ];
                        fsExitMethods.forEach(function(fnName) {
                            try {
                                document[fnName] = function() {
                                    return __exitPseudoFs();
                                };
                                if (typeof Document !== 'undefined' && Document.prototype) {
                                    Document.prototype[fnName] = function() {
                                        return __exitPseudoFs();
                                    };
                                }
                            } catch (e) {}
                        });

                        try {
                            Object.defineProperty(document, 'fullscreenEnabled', { get: function() { return true; }, configurable: true });
                            Object.defineProperty(document, 'webkitFullscreenEnabled', { get: function() { return true; }, configurable: true });
                            Object.defineProperty(document, 'fullscreenElement', { get: function() { return __fsHost; }, configurable: true });
                            Object.defineProperty(document, 'webkitFullscreenElement', { get: function() { return __fsHost; }, configurable: true });
                            Object.defineProperty(document, 'fullscreen', { get: function() { return !!__fsHost; }, configurable: true });
                            Object.defineProperty(document, 'webkitIsFullScreen', { get: function() { return !!__fsHost; }, configurable: true });
                        } catch (e) {}

                        try {
                            if (typeof ShadowRoot !== 'undefined' && ShadowRoot.prototype) {
                                Object.defineProperty(ShadowRoot.prototype, 'fullscreenElement', {
                                    get: function() {
                                        return (__fsInner && __fsInner.getRootNode && __fsInner.getRootNode() === this) ? __fsInner : null;
                                    },
                                    configurable: true
                                });
                            }
                        } catch (e) {}

                        document.addEventListener('keydown', function(e) {
                            if (e.key === 'Escape' && __fsHost) {
                                __exitPseudoFs();
                            }
                        });
                    }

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

        Thread {
            try {
                val ruffleCode = URL("https://cdn.jsdelivr.net/npm/@ruffle-rs/ruffle/ruffle.js").readText()
                cachedRuffleJs = ruffleCode
                isDownloadingRuffle = false
                runOnUiThread { evalRufflePayload(ruffleCode) }
            } catch (e: Exception) {
                isDownloadingRuffle = false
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
                    openUrlMode: "allow"
                };
                $ruffleCode
                console.warn('Ruffle inyectado directo OK (publicPath self)');

                setTimeout(function() {
                    try {
                        var already = document.querySelector('ruffle-object, ruffle-embed, ruffle-player');
                        var obj = document.querySelector('object, embed');
                        var onGamePage = window.location.pathname.indexOf('/game') !== -1;

                        if (!already && (obj || onGamePage) && window.RufflePlayer && window.RufflePlayer.newest) {
                            var swfUrl = 'https://cdn.galaxylifegame.net/Star.swf';
                            var loadOpts = { url: swfUrl };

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
                console.warn('SWF/Container count: ' + objs.length);
                objs.forEach(function(el, i) {
                    var info = el.tagName + ' src=' + (el.src || el.data || '');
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

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            hideSystemBars()
        }
    }

    override fun onBackPressed() {
        if (customFullscreenView != null) {
            hideCustomFullscreenView()
            return
        }
        val wv = webView
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            super.onBackPressed()
        }
    }
}