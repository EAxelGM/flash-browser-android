package com.custom.galaxylifebrowser

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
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

class MainActivity : AppCompatActivity() {

    private var webView: WebView? = null
    private lateinit var touchPad: View
    private lateinit var cursorView: TextView
    private lateinit var logText: TextView
    private lateinit var logScroll: ScrollView
    private val logs = StringBuilder()

    private var mouseMode = true
    private var isDragging = false
    private var showDebug = false
    private var cursorX = 500f
    private var cursorY = 300f
    private var lastTouchX = 0f
    private var lastTouchY = 0f

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        try {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

            val root = FrameLayout(this).apply {
                setBackgroundColor(Color.BLACK)
            }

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
                    userAgentString =
                        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
                }

                webChromeClient = object : WebChromeClient() {
                    override fun onConsoleMessage(cm: ConsoleMessage?): Boolean {
                        cm?.let {
                            val tag = it.messageLevel().name
                            if (tag == "ERROR" || tag == "WARNING" || it.message().contains("ruffle", true) || it.message().contains("swf", true)) {
                                appendLog("[$tag] ${it.message()}")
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
                    ): android.webkit.WebResourceResponse? {
                        val urlStr = request?.url?.toString() ?: return null
                        val method = request.method ?: "GET"

                        if (urlStr.contains(".wasm") || urlStr.contains("Star.swf")) {
                            appendLog("[INTERCEPT] $method $urlStr")
                            val corsHeaders = mapOf(
                                "Access-Control-Allow-Origin" to "*",
                                "Access-Control-Allow-Methods" to "GET, POST, OPTIONS",
                                "Access-Control-Allow-Headers" to "*",
                                "Cross-Origin-Resource-Policy" to "cross-origin"
                            )

                            if (method.equals("OPTIONS", ignoreCase = true)) {
                                return android.webkit.WebResourceResponse(
                                    "text/plain",
                                    "UTF-8",
                                    200,
                                    "OK",
                                    corsHeaders,
                                    java.io.ByteArrayInputStream(ByteArray(0))
                                )
                            }

                            return try {
                                val conn = java.net.URL(urlStr).openConnection() as java.net.HttpURLConnection
                                conn.connectTimeout = 10000
                                conn.readTimeout = 20000
                                val mime = if (urlStr.contains(".wasm")) "application/wasm" else "application/x-shockwave-flash"
                                android.webkit.WebResourceResponse(
                                    mime,
                                    "UTF-8",
                                    200,
                                    "OK",
                                    corsHeaders,
                                    conn.inputStream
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
                    setMargins(12, 12, 190, 0)
                }
                addView(logText)
            }
            root.addView(logScroll)

            // Panel flotante de controles (derecha)
            val controls = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.END
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.END or Gravity.CENTER_VERTICAL
                ).apply {
                    setMargins(0, 0, 18, 0)
                }
            }

            val btnMode = makeHudButton("Modo: Ratón")
            val btnClick = makeHudButton("CLIC")
            val btnDrag = makeHudButton("Arrastrar: OFF")
            val btnZoomIn = makeHudButton("Zoom +")
            val btnZoomOut = makeHudButton("Zoom -")
            val btnReload = makeHudButton("Recargar")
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
            btnReload.setOnClickListener { webView?.reload() }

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
            controls.addView(btnDebug)
            root.addView(controls)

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
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#B31A1D24"))
                cornerRadius = 18f
                setStroke(2, Color.parseColor("#66FFFFFF"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(0, 6, 0, 6)
            }
            setPadding(22, 10, 22, 10)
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
                        pluginsArr.namedItem = function(n) { return n === 'Shockwave Flash' ? fakePlugin : null; };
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

        // Descargar Ruffle desde Android (Kotlin) e inyectarlo directo para saltarse la CSP
        Thread {
            try {
                val ruffleCode = java.net.URL("https://cdn.jsdelivr.net/npm/@ruffle-rs/ruffle/ruffle.js").readText()
                runOnUiThread {
                    val initJs = """
                        if (!window.__ruffleInjected) {
                            window.__ruffleInjected = true;
                            window.RufflePlayer = window.RufflePlayer || {};
                            window.RufflePlayer.config = {
                                publicPath: "https://cdn.jsdelivr.net/npm/@ruffle-rs/ruffle/",
                                autoplay: "on",
                                unmuteOverlay: "hidden",
                                quality: "medium",
                                letterbox: "on",
                                polyfills: true,
                                allowScriptAccess: true,
                                openUrlMode: "allow"
                            };
                            $ruffleCode
                            console.warn('Ruffle inyectado directo OK (sin CSP)');

                                                        // Forzar carga de Star.swf aunque el <object> ya no exista
                            setTimeout(function() {
                                try {
                                    var already = document.querySelector('ruffle-object, ruffle-embed, ruffle-player');
                                    if (!already && window.RufflePlayer && window.RufflePlayer.newest) {
                                        var obj = document.querySelector('object, embed');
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
                                        player.load('https://cdn.galaxylifegame.net/Star.swf');
                                        console.warn('Forzado Star.swf OK (obj=' + !!obj + ')');
                                    } else {
                                        console.warn('Ya existe player=' + !!already);
                                    }
                                } catch(e) {
                                    console.error('Force load err: ' + e);
                                }
                            }, 2000);
                        }
                    """.trimIndent()
                    webView?.evaluateJavascript(initJs, null)
                }
            } catch (e: Exception) {
                appendLog("[RUFFLE_DL_ERR] ${e.message}")
            }
        }.start()
    }


    private fun forceRuffleScan() {
        val js = """
            (function(){
                var objs = document.querySelectorAll('object, embed, ruffle-object, ruffle-embed, iframe');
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

    override fun onBackPressed() {
        val wv = webView
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            super.onBackPressed()
        }
    }
}
