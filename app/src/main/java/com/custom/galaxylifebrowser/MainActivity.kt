package com.custom.galaxylifebrowser

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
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
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private var webView: WebView? = null
    private lateinit var touchPad: View
    private lateinit var cursorView: CursorPointerView
    private lateinit var logText: TextView
    private lateinit var logScroll: ScrollView
    private lateinit var btnDragRef: Button
    private lateinit var btnPageZoomReset: Button
    private val logs = StringBuilder()

    @Volatile
    private var cachedRuffleJs: String? = null
    @Volatile
    private var isDownloadingRuffle = false
    @Volatile
    private var ruffleVersionToken = 0

    private var mouseMode = true
    private var isDragging = false
    private var showDebug = false
    private var pageZoom = 1.0f
    private var cursorX = 500f
    private var cursorY = 300f
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var cursorTipOffset = 0f

    private val desktopUserAgent =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

    private inner class CursorPointerView(context: Context) : View(context) {
        private val d = resources.displayMetrics.density
        private val tipOffset = 2f * d
        private val arrowW = (18f * d).roundToInt()
        private val arrowH = (22f * d).roundToInt()
        private val path = Path()
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.YELLOW
            style = Paint.Style.FILL
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.STROKE
            strokeWidth = 1.6f * d
            strokeJoin = Paint.Join.ROUND
        }

        init {
            cursorTipOffset = tipOffset
            // La punta exacta de la flecha está en (tipOffset, tipOffset)
            // para que al posicionar (x - tipOffset, y - tipOffset) el clic coincida al píxel
            path.moveTo(tipOffset, tipOffset)
            path.lineTo(tipOffset, tipOffset + 15f * d)
            path.lineTo(tipOffset + 4.2f * d, tipOffset + 11.4f * d)
            path.lineTo(tipOffset + 7.2f * d, tipOffset + 17.6f * d)
            path.lineTo(tipOffset + 9.6f * d, tipOffset + 16.4f * d)
            path.lineTo(tipOffset + 6.6f * d, tipOffset + 10.2f * d)
            path.lineTo(tipOffset + 11.5f * d, tipOffset + 10.2f * d)
            path.close()
            isClickable = false
            isFocusable = false
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            setMeasuredDimension(arrowW, arrowH)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            canvas.drawPath(path, fillPaint)
            canvas.drawPath(path, strokePaint)
        }
    }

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
                                msg.contains("[CLICK]", true)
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
                        if (kotlin.math.abs(pageZoom - 1.0f) >= 0.01f) {
                            applyPageZoom(pageZoom)
                        }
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

            // Cursor visual exacto (la punta coincide con cursorX, cursorY)
            cursorView = CursorPointerView(this).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                )
            }
            updateCursorPosition()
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

                        val maxX = (root.width - 1).coerceAtLeast(1).toFloat()
                        val maxY = (root.height - 1).coerceAtLeast(1).toFloat()
                        cursorX = (cursorX + dx).coerceIn(0f, maxX)
                        cursorY = (cursorY + dy).coerceIn(0f, maxY)
                        updateCursorPosition()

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
                    setMargins(dp(6), dp(6), dp(130), 0)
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
            btnDragRef = btnDrag

            // Fila de Zoom literal de la página (más chica / más grande)
            val pageZoomRow = makeHudRow()
            val btnPageZoomOut = makeHudButton("Pág -", sideMarginDp = 1)
            btnPageZoomReset = makeHudButton("100%", sideMarginDp = 1)
            val btnPageZoomIn = makeHudButton("Pág +", sideMarginDp = 1)
            pageZoomRow.addView(btnPageZoomOut)
            pageZoomRow.addView(btnPageZoomReset)
            pageZoomRow.addView(btnPageZoomIn)

            // Fila de Zoom de la rueda del ratón (cámara del mapa dentro de Flash)
            val mapZoomRow = makeHudRow()
            val btnWheelOut = makeHudButton("Mapa -", sideMarginDp = 1)
            val btnWheelIn = makeHudButton("Mapa +", sideMarginDp = 1)
            mapZoomRow.addView(btnWheelOut)
            mapZoomRow.addView(btnWheelIn)

            // Fila de Recargar / Debug
            val utilRow = makeHudRow()
            val btnReload = makeHudButton("Recargar", sideMarginDp = 1)
            val btnDebug = makeHudButton("Debug", sideMarginDp = 1)
            utilRow.addView(btnReload)
            utilRow.addView(btnDebug)

            // Botones para limpiar caché
            val clearRow = makeHudRow()
            val btnClearCache = makeHudButton("Caché", sideMarginDp = 1).apply {
                background = makeButtonBg("#B32B241A", "#80FFD280")
            }
            val btnClearAll = makeHudButton("Limpiar todo", sideMarginDp = 1).apply {
                background = makeButtonBg("#B32B1A1D", "#80FF9999")
            }
            clearRow.addView(btnClearCache)
            clearRow.addView(btnClearAll)

            btnMode.setOnClickListener {
                if (isDragging) {
                    isDragging = false
                    dispatchJsMouse("mouseup", cursorX, cursorY)
                    btnDrag.text = "Arrastrar: OFF"
                }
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

            btnPageZoomOut.setOnClickListener { applyPageZoom(pageZoom - 0.1f) }
            btnPageZoomIn.setOnClickListener { applyPageZoom(pageZoom + 0.1f) }
            btnPageZoomReset.setOnClickListener { applyPageZoom(1.0f) }

            btnWheelIn.setOnClickListener { dispatchJsWheel(-120, cursorX, cursorY) }
            btnWheelOut.setOnClickListener { dispatchJsWheel(120, cursorX, cursorY) }

            btnReload.setOnClickListener {
                isDragging = false
                btnDrag.text = "Arrastrar: OFF"
                webView?.reload()
            }

            btnClearCache.setOnClickListener { clearWebCacheOnly() }

            btnClearAll.setOnClickListener {
                AlertDialog.Builder(this)
                    .setTitle("Limpiar todo")
                    .setMessage("¿Borrar caché, cookies, historial y datos de sesión de la página? Tendrás que volver a iniciar sesión.")
                    .setPositiveButton("Limpiar") { _, _ ->
                        clearAllDataAndCookies()
                    }
                    .setNegativeButton("Cancelar", null)
                    .show()
            }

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
            controls.addView(pageZoomRow)
            controls.addView(mapZoomRow)
            controls.addView(utilRow)
            controls.addView(clearRow)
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

    private fun updateCursorPosition() {
        cursorView.x = cursorX - cursorTipOffset
        cursorView.y = cursorY - cursorTipOffset
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }

    private fun makeButtonBg(fillHex: String, strokeHex: String): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadius = dp(6).toFloat()
            setStroke(dp(1).coerceAtLeast(1), Color.parseColor(strokeHex))
        }
    }

    private fun makeHudRow(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
    }

    private fun applyPageZoom(targetZoom: Float) {
        val clamped = ((targetZoom * 10f).roundToInt() / 10f).coerceIn(0.5f, 2.0f)
        pageZoom = clamped
        val percent = (clamped * 100f).roundToInt()
        btnPageZoomReset.text = "$percent%"
        val zStr = String.format(Locale.US, "%.2f", clamped)
        val js = """
            (function(){
                var z = $zStr;
                var root = document.documentElement;
                if (!root) return;
                if (Math.abs(z - 1.0) < 0.01) {
                    root.style.zoom = '';
                    root.style.width = '';
                    root.style.minHeight = '';
                    if (document.body && document.body.dataset.origOverflow !== undefined) {
                        document.body.style.overflow = document.body.dataset.origOverflow;
                        delete document.body.dataset.origOverflow;
                    }
                } else {
                    if (document.body && document.body.dataset.origOverflow === undefined) {
                        document.body.dataset.origOverflow = document.body.style.overflow || '';
                    }
                    root.style.width = '';
                    root.style.minHeight = '';
                    root.style.zoom = String(z);
                    if (z < 1.0) {
                        var r = root.getBoundingClientRect();
                        if (r.width > 0 && r.width < window.innerWidth - 2) {
                            root.style.width = (100 / z) + '%';
                        }
                        if (r.height > 0 && r.height < window.innerHeight - 2) {
                            root.style.minHeight = (100 / z) + '%';
                        }
                    } else if (document.body) {
                        document.body.style.overflow = 'auto';
                    }
                }
                window.dispatchEvent(new Event('resize'));
            })();
        """.trimIndent()
        webView?.evaluateJavascript(js, null)
        appendLog("[ZOOM] Página al $percent%")
    }

    private fun clearWebCacheOnly() {
        isDragging = false
        btnDragRef.text = "Arrastrar: OFF"
        ruffleVersionToken++
        cachedRuffleJs = null
        isDownloadingRuffle = false
        webView?.clearCache(true)
        appendLog("[CACHE] Caché y copia de Ruffle limpiados (sesión conservada)")
        Toast.makeText(this, "Caché limpiado (sesión conservada)", Toast.LENGTH_SHORT).show()
        webView?.reload()
    }

    private fun clearAllDataAndCookies() {
        isDragging = false
        btnDragRef.text = "Arrastrar: OFF"
        ruffleVersionToken++
        cachedRuffleJs = null
        isDownloadingRuffle = false
        val wv = webView
        wv?.stopLoading()
        wv?.clearCache(true)
        wv?.clearHistory()
        @Suppress("DEPRECATION")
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
                    Toast.makeText(this, "Caché, cookies y datos limpiados", Toast.LENGTH_SHORT).show()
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

    private fun makeHudButton(label: String, sideMarginDp: Int = 0): Button {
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
            background = makeButtonBg("#B31A1D24", "#66FFFFFF")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(dp(sideMarginDp), dp(2), dp(sideMarginDp), dp(2))
            }
            setPadding(dp(7), dp(4), dp(7), dp(4))
        }
    }

    private fun toViewportFractions(rawX: Float, rawY: Float): Pair<String, String> {
        val wv = webView
        val w = (wv?.width ?: 1).coerceAtLeast(1).toFloat()
        val h = (wv?.height ?: 1).coerceAtLeast(1).toFloat()
        val fx = (rawX / w).coerceIn(0f, 1f)
        val fy = (rawY / h).coerceIn(0f, 1f)
        return Pair(
            String.format(Locale.US, "%.6f", fx),
            String.format(Locale.US, "%.6f", fy)
        )
    }

    private fun dispatchJsMouse(type: String, rawX: Float, rawY: Float) {
        val (fxStr, fyStr) = toViewportFractions(rawX, rawY)
        val buttons = if (isDragging || type == "mousedown") 1 else 0
        val detail = if (type == "mousemove") 0 else 1
        val pressure = if (buttons == 1) "0.5" else "0"
        val pointerType = when (type) {
            "mousemove" -> "pointermove"
            "mousedown" -> "pointerdown"
            else -> "pointerup"
        }
        val js = """
            (function(){
                var vv = window.visualViewport;
                var x = vv ? (vv.offsetLeft + $fxStr * vv.width) : ($fxStr * window.innerWidth);
                var y = vv ? (vv.offsetTop + $fyStr * vv.height) : ($fyStr * window.innerHeight);
                var el = document.elementFromPoint(x, y) || document.body || document.documentElement;
                var guard = 0;
                while (el && el.shadowRoot && guard < 10) {
                    var inner = el.shadowRoot.elementFromPoint(x, y);
                    if (!inner || inner === el) break;
                    el = inner;
                    guard++;
                }
                if (!el) return;
                var base = {
                    bubbles:true, cancelable:true, composed:true, view:window,
                    clientX:x, clientY:y, screenX:x, screenY:y,
                    button:0, buttons:$buttons, detail:$detail
                };
                var pOpts = Object.assign({}, base, {
                    pointerId:1, pointerType:'mouse', isPrimary:true,
                    width:1, height:1, pressure:$pressure
                });
                if ('$type' === 'mousemove' && window.__lastHoverEl && window.__lastHoverEl !== el) {
                    var oldEl = window.__lastHoverEl;
                    try {
                        oldEl.dispatchEvent(new PointerEvent('pointerout', pOpts));
                        oldEl.dispatchEvent(new MouseEvent('mouseout', base));
                        el.dispatchEvent(new PointerEvent('pointerover', pOpts));
                        el.dispatchEvent(new MouseEvent('mouseover', base));
                    } catch(_) {}
                }
                window.__lastHoverEl = el;
                var notCanceled = el.dispatchEvent(new PointerEvent('$pointerType', pOpts));
                if (notCanceled || el.tagName !== 'CANVAS') {
                    el.dispatchEvent(new MouseEvent('$type', base));
                }
            })();
        """.trimIndent()
        webView?.evaluateJavascript(js, null)
    }

    private fun dispatchJsClick(rawX: Float, rawY: Float) {
        val (fxStr, fyStr) = toViewportFractions(rawX, rawY)
        val debugFlag = if (showDebug) "true" else "false"
        val js = """
            (function(){
                var vv = window.visualViewport;
                var x = vv ? (vv.offsetLeft + $fxStr * vv.width) : ($fxStr * window.innerWidth);
                var y = vv ? (vv.offsetTop + $fyStr * vv.height) : ($fyStr * window.innerHeight);
                var el = document.elementFromPoint(x, y) || document.body || document.documentElement;
                var guard = 0;
                while (el && el.shadowRoot && guard < 10) {
                    var inner = el.shadowRoot.elementFromPoint(x, y);
                    if (!inner || inner === el) break;
                    el = inner;
                    guard++;
                }
                if (!el) return;
                var upBase = {
                    bubbles:true, cancelable:true, composed:true, view:window,
                    clientX:x, clientY:y, screenX:x, screenY:y,
                    button:0, buttons:0, detail:0
                };
                var downBase = {
                    bubbles:true, cancelable:true, composed:true, view:window,
                    clientX:x, clientY:y, screenX:x, screenY:y,
                    button:0, buttons:1, detail:1
                };
                var releaseBase = {
                    bubbles:true, cancelable:true, composed:true, view:window,
                    clientX:x, clientY:y, screenX:x, screenY:y,
                    button:0, buttons:0, detail:1
                };
                var upP = Object.assign({}, upBase, {
                    pointerId:1, pointerType:'mouse', isPrimary:true, width:1, height:1, pressure:0
                });
                var downP = Object.assign({}, downBase, {
                    pointerId:1, pointerType:'mouse', isPrimary:true, width:1, height:1, pressure:0.5
                });
                var releaseP = Object.assign({}, releaseBase, {
                    pointerId:1, pointerType:'mouse', isPrimary:true, width:1, height:1, pressure:0
                });

                try {
                    if (el.tagName === 'CANVAS' && document.activeElement !== el && typeof el.focus === 'function') {
                        el.focus({preventScroll:true});
                    }
                } catch(_) {}

                if (window.__lastHoverEl && window.__lastHoverEl !== el) {
                    try {
                        window.__lastHoverEl.dispatchEvent(new PointerEvent('pointerout', upP));
                        window.__lastHoverEl.dispatchEvent(new MouseEvent('mouseout', upBase));
                    } catch(_) {}
                }
                window.__lastHoverEl = el;
                el.dispatchEvent(new PointerEvent('pointerover', upP));
                el.dispatchEvent(new MouseEvent('mouseover', upBase));
                el.dispatchEvent(new PointerEvent('pointermove', upP));
                el.dispatchEvent(new MouseEvent('mousemove', upBase));

                setTimeout(function(){
                    var pdAllowed = el.dispatchEvent(new PointerEvent('pointerdown', downP));
                    if (pdAllowed || el.tagName !== 'CANVAS') {
                        el.dispatchEvent(new MouseEvent('mousedown', downBase));
                    }
                    setTimeout(function(){
                        var puAllowed = el.dispatchEvent(new PointerEvent('pointerup', releaseP));
                        if (puAllowed || el.tagName !== 'CANVAS') {
                            el.dispatchEvent(new MouseEvent('mouseup', releaseBase));
                            el.dispatchEvent(new MouseEvent('click', releaseBase));
                        }
                        if ($debugFlag) {
                            var sc = vv ? vv.scale.toFixed(2) : '1.00';
                            console.warn('[CLICK] tag=' + el.tagName + ' xy=' + Math.round(x) + ',' + Math.round(y) +
                                ' vvScale=' + sc + ' pdAllow=' + pdAllowed + ' puAllow=' + puAllowed);
                        }
                    }, 85);
                }, 20);
            })();
        """.trimIndent()
        webView?.evaluateJavascript(js, null)
    }

    private fun dispatchJsWheel(deltaY: Int, rawX: Float, rawY: Float) {
        val (fxStr, fyStr) = toViewportFractions(rawX, rawY)
        val js = """
            (function(){
                var vv = window.visualViewport;
                var x = vv ? (vv.offsetLeft + $fxStr * vv.width) : ($fxStr * window.innerWidth);
                var y = vv ? (vv.offsetTop + $fyStr * vv.height) : ($fyStr * window.innerHeight);
                var el = document.elementFromPoint(x, y) || document.body || document.documentElement;
                var guard = 0;
                while (el && el.shadowRoot && guard < 10) {
                    var inner = el.shadowRoot.elementFromPoint(x, y);
                    if (!inner || inner === el) break;
                    el = inner;
                    guard++;
                }
                if (!el) return;
                el.dispatchEvent(new WheelEvent('wheel', {
                    bubbles:true, cancelable:true, composed:true, view:window,
                    clientX:x, clientY:y, screenX:x, screenY:y, deltaY:$deltaY, deltaMode:0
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
                var vv = window.visualViewport;
                var infoVV = vv ? ('vv=' + Math.round(vv.width) + 'x' + Math.round(vv.height) + '@' + vv.scale.toFixed(2)) : 'vv=none';
                console.warn('SWF/Container count: ' + objs.length + ' ' + infoVV + ' zoom=' + (document.documentElement.style.zoom || '1'));
                objs.forEach(function(el, i) {
                    var r = el.getBoundingClientRect();
                    var info = el.tagName + ' ' + Math.round(r.width) + 'x' + Math.round(r.height) + ' src=' + (el.src || el.data || '');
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