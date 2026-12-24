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
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

class MainActivity : AppCompatActivity() {

    private var webView: WebView? = null
    private lateinit var touchPad: View
    private lateinit var cursorView: TextView
    private var mouseMode = true
    private var isDragging = false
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
                webChromeClient = WebChromeClient()
                webViewClient = object : WebViewClient() {
                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                        super.onPageStarted(view, url, favicon)
                        injectFlashSpoofAndRuffle()
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        injectFlashSpoofAndRuffle()
                    }
                }
            }
            webView = wv

            try {
                CookieManager.getInstance().apply {
                    setAcceptCookie(true)
                    setAcceptThirdPartyCookies(wv, true)
                }
            } catch (_: Exception) {
                // Evita crash si el WebView del sistema no permite cookies de terceros en ese instante
            }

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

            btnClick.setOnClickListener {
                dispatchJsClick(cursorX, cursorY)
            }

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

            controls.addView(btnMode)
            controls.addView(btnClick)
            controls.addView(btnDrag)
            controls.addView(btnZoomIn)
            controls.addView(btnZoomOut)
            controls.addView(btnReload)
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
            setPadding(22, 12, 22, 12)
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
        val js = """
            (function(){
                // 1. Simular que el navegador tiene Adobe Flash instalado
                try {
                    if (!navigator.mimeTypes || !navigator.mimeTypes['application/x-shockwave-flash']) {
                        const fakePlugin = {
                            name: 'Shockwave Flash',
                            filename: 'pepflashplayer.dll',
                            description: 'Shockwave Flash 32.0 r0',
                            length: 1,
                            0: { type: 'application/x-shockwave-flash', suffixes: 'swf', description: 'Shockwave Flash' }
                        };
                        const fakeMime = {
                            type: 'application/x-shockwave-flash',
                            suffixes: 'swf',
                            description: 'Shockwave Flash',
                            enabledPlugin: fakePlugin
                        };
                        Object.defineProperty(navigator, 'plugins', {
                            get: () => {
                                const arr = [fakePlugin];
                                arr['Shockwave Flash'] = fakePlugin;
                                return arr;
                            },
                            configurable: true
                        });
                        Object.defineProperty(navigator, 'mimeTypes', {
                            get: () => {
                                const arr = [fakeMime];
                                arr['application/x-shockwave-flash'] = fakeMime;
                                return arr;
                            },
                            configurable: true
                        });
                    }
                } catch(e) {}

                // 2. Cargar Ruffle desde jsDelivr
                if (!window.__ruffleInjected) {
                    window.__ruffleInjected = true;
                    window.RufflePlayer = window.RufflePlayer || {};
                    window.RufflePlayer.config = {
                        autoplay: "on",
                        unmuteOverlay: "hidden",
                        quality: "medium",
                        letterbox: "on",
                        polyfills: true
                    };
                    var s = document.createElement('script');
                    s.src = 'https://cdn.jsdelivr.net/npm/@ruffle-rs/ruffle';
                    s.crossOrigin = 'anonymous';
                    (document.head || document.documentElement).appendChild(s);
                }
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
