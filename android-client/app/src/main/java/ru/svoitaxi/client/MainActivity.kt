package ru.svoitaxi.client

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.WindowInsetsController
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceResponse
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.view.ViewGroup
import com.google.firebase.messaging.FirebaseMessaging

class MainActivity : Activity() {
    companion object {
        const val EXTRA_ORDER_URL = "svoi_order_url"
        private const val NOTIFICATION_PERMISSION_REQUEST = 2401
        private const val SPLASH_MIN_MS = 1000L
        private const val LOAD_TIMEOUT_MS = 10_000L
        private const val STATE_LAST_URL = "svoi_last_trusted_url"
    }

    private lateinit var webView: WebView
    private lateinit var errorPanel: View
    private lateinit var splashView: View
    private lateinit var updateManager: ClientUpdateManager
    private var splashStartedAt = 0L
    private var splashHideScheduled = false
    private var notificationPermissionRequestedThisSession = false
    private val handler = Handler(Looper.getMainLooper())
    private val recovery = WebViewRecovery()
    private var foreground = false
    private var pausedAt: Long? = null
    private var lastTrustedUrl = AllowedUrlPolicy.HOME_URL
    private var pageFailed = false
    private var explicitLoadPending = false
    private var probeGeneration = 0L
    private val loadWatchdog = Runnable {
        if (foreground && !isFinishing && !isDestroyed && !pageFailed) {
            recoverOrShowError()
        }
    }

    private val hideSplashRunnable = Runnable {
        if (::splashView.isInitialized && splashView.visibility == View.VISIBLE) {
            // Do not depend on a view animation's end callback surviving backgrounding.
            hideSplashImmediately()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        webView = findViewById(R.id.webView)
        errorPanel = findViewById(R.id.errorPanel)
        splashView = findViewById(R.id.splashView)
        splashStartedAt = SystemClock.elapsedRealtime()
        useSplashSystemBars()
        updateManager = ClientUpdateManager(this)
        updateManager.start()

        findViewById<Button>(R.id.retryButton).setOnClickListener {
            // A retry must not reuse a WebView that may still be unresponsive.
            replaceWebView(rendererGone = false)
            loadInternalUrl(lastTrustedUrl)
        }

        configureWebView()

        val orderUrl = OrderDeepLink.normalize(intent?.getStringExtra(EXTRA_ORDER_URL))
        // WebView.restoreState restores navigation history, not displayed page data.
        // Recreate the trusted page explicitly after Android destroys this Activity.
        val restoredUrl = savedInstanceState?.getString(STATE_LAST_URL)
            ?.let(AllowedUrlPolicy::normalizedInternal)
        loadInternalUrl(orderUrl ?: restoredUrl ?: AllowedUrlPolicy.HOME_URL)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        OrderDeepLink.normalize(intent.getStringExtra(EXTRA_ORDER_URL))?.let(::loadInternalUrl)
    }

    override fun onResume() {
        super.onResume()
        foreground = true
        webView.onResume()
        AppVisibility.set(this)
        val awaySince = pausedAt
        pausedAt = null
        if (!pageFailed) {
            if (splashView.visibility == View.VISIBLE && !splashHideScheduled) {
                armWatchdog()
            } else if (awaySince != null &&
                WebViewRecovery.shouldProbe(SystemClock.elapsedRealtime() - awaySince)) {
                probeResumedPage()
            }
        }
        dispatchStoredFcmToken()
        refreshFcmToken()
        if (::updateManager.isInitialized) updateManager.onResume()
    }

    override fun onPause() {
        foreground = false
        pausedAt = SystemClock.elapsedRealtime()
        rememberCurrentUrl()
        cancelWatchdog()
        webView.onPause()
        AppVisibility.clear(this)
        super.onPause()
    }

    @Suppress("SetJavaScriptEnabled")
    private fun configureWebView() {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val raw = request.url.toString()
                if (AllowedUrlPolicy.isInternal(raw)) return false

                val scheme = request.url.scheme?.lowercase()
                if (scheme == "https" || scheme == "http") {
                    runCatching {
                        startActivity(Intent(Intent.ACTION_VIEW, request.url))
                    }
                }
                return true
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                if (view === webView && !pageFailed && !explicitLoadPending && AllowedUrlPolicy.isInternal(url)) {
                    lastTrustedUrl = url
                }
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                if (view === webView && !pageFailed && !explicitLoadPending && AllowedUrlPolicy.isInternal(url)) {
                    lastTrustedUrl = url
                }
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (view === webView && !pageFailed && view.url == url && AllowedUrlPolicy.isInternal(url)) {
                    explicitLoadPending = false
                    lastTrustedUrl = url
                    cancelWatchdog()
                    recovery.reset()
                    errorPanel.visibility = View.GONE
                    webView.visibility = View.VISIBLE
                    ensureClientRuntimeLoaded()
                    dispatchStoredFcmToken()
                    hideSplashWhenReady()
                    requestNotificationPermissionIfNeeded()
                }
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError
            ) {
                if (view === webView && request.isForMainFrame) {
                    showConnectionError()
                }
            }

            override fun onReceivedHttpError(
                view: WebView,
                request: WebResourceRequest,
                errorResponse: WebResourceResponse
            ) {
                if (view === webView && request.isForMainFrame && errorResponse.statusCode >= 500) {
                    showConnectionError()
                }
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                // A WebView whose renderer died must never be reused.
                if (view === webView) recoverOrShowError(rendererGone = true)
                return true
            }
        }
    }

    private fun rememberCurrentUrl() {
        if (!pageFailed && !explicitLoadPending) webView.url?.let(AllowedUrlPolicy::normalizedInternal)?.let {
            lastTrustedUrl = it
        }
    }

    private fun cancelWatchdog() {
        handler.removeCallbacks(loadWatchdog)
        probeGeneration++
    }

    private fun armWatchdog() {
        cancelWatchdog()
        if (foreground && !pageFailed) handler.postDelayed(loadWatchdog, LOAD_TIMEOUT_MS)
    }

    private fun probeResumedPage() {
        rememberCurrentUrl()
        armWatchdog()
        val generation = probeGeneration
        val currentView = webView
        val url = currentView.url
        if (url == null || !AllowedUrlPolicy.isInternal(url)) return
        currentView.evaluateJavascript(
            "Boolean(document.body && document.body.childElementCount && document.readyState !== 'loading')"
        ) { result ->
            if (foreground && currentView === webView && generation == probeGeneration &&
                !pageFailed && result == "true") {
                cancelWatchdog()
                recovery.reset()
                hideSplashWhenReady()
            }
        }
    }

    private fun replaceWebView(rendererGone: Boolean) {
        val old = webView
        val parent = old.parent as ViewGroup
        val index = parent.indexOfChild(old)
        val params = old.layoutParams
        if (!rendererGone) {
            old.stopLoading()
            old.webViewClient = WebViewClient()
        }
        parent.removeView(old)
        old.destroy()
        webView = WebView(this).apply { id = R.id.webView }
        parent.addView(webView, index, params)
        configureWebView()
        if (!foreground) webView.onPause()
    }

    private fun recoverOrShowError(rendererGone: Boolean = false) {
        cancelWatchdog()
        if (!rendererGone) rememberCurrentUrl()
        if (rendererGone && pageFailed) {
            replaceWebView(rendererGone = true)
            webView.visibility = View.GONE
            return
        }
        val mayRetry = recovery.takeAutomaticRetry()
        if (rendererGone || mayRetry) replaceWebView(rendererGone)
        if (!mayRetry) {
            showConnectionError()
            return
        }
        beginLoad(lastTrustedUrl)
    }

    private fun showConnectionError() {
        if (pageFailed) return
        cancelWatchdog()
        pageFailed = true
        explicitLoadPending = false
        hideSplashImmediately()
        webView.stopLoading()
        webView.visibility = View.GONE
        errorPanel.visibility = View.VISIBLE
    }

    private fun showSplash() {
        handler.removeCallbacks(hideSplashRunnable)
        splashView.animate().cancel()
        splashHideScheduled = false
        splashStartedAt = SystemClock.elapsedRealtime()
        splashView.alpha = 1f
        splashView.visibility = View.VISIBLE
        useSplashSystemBars()
    }

    private fun hideSplashWhenReady() {
        if (splashView.visibility != View.VISIBLE || splashHideScheduled) return
        splashHideScheduled = true
        val elapsed = SystemClock.elapsedRealtime() - splashStartedAt
        val delay = (SPLASH_MIN_MS - elapsed).coerceAtLeast(0L)
        handler.postDelayed(hideSplashRunnable, delay)
    }

    private fun hideSplashImmediately() {
        handler.removeCallbacks(hideSplashRunnable)
        splashView.animate().cancel()
        splashHideScheduled = false
        splashView.alpha = 1f
        splashView.visibility = View.GONE
        useAppSystemBars()
    }

    private fun useSplashSystemBars() {
        window.statusBarColor = Color.WHITE
        window.navigationBarColor = Color.WHITE
        setLightSystemBarIcons(true)
    }

    private fun useAppSystemBars() {
        window.statusBarColor = Color.rgb(11, 11, 11)
        window.navigationBarColor = Color.rgb(11, 11, 11)
        setLightSystemBarIcons(false)
    }

    @Suppress("DEPRECATION")
    private fun setLightSystemBarIcons(light: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(if (light) mask else 0, mask)
        } else {
            window.decorView.systemUiVisibility = if (light) {
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            } else {
                0
            }
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        if (notificationPermissionRequestedThisSession) return

        notificationPermissionRequestedThisSession = true
        requestPermissions(
            arrayOf(Manifest.permission.POST_NOTIFICATIONS),
            NOTIFICATION_PERMISSION_REQUEST
        )
    }

    private fun refreshFcmToken() {
        FirebaseMessaging.getInstance().token.addOnSuccessListener { token ->
            if (token.isNullOrBlank()) return@addOnSuccessListener
            FcmTokenStore.save(this, token)
            dispatchFcmToken(token)
        }
    }

    private fun dispatchStoredFcmToken() {
        val token = FcmTokenStore.read(this)
        if (token.isNotBlank()) dispatchFcmToken(token)
    }

    private fun ensureClientRuntimeLoaded() {
        val script = """
            (()=>{
              if(window.__SVOI_CLIENT_RUNTIME__||document.querySelector('script[data-svoi-client-runtime]'))return;
              const s=document.createElement('script');
              s.src='/client-runtime.js?v=4';
              s.async=false;
              s.dataset.svoiClientRuntime='1';
              (document.head||document.documentElement).appendChild(s);
            })();
        """.trimIndent()
        dispatchIfTrusted(script)
    }

    fun dispatchFcmToken(token: String) {
        val clean = token.trim()
        if (clean.isEmpty()) return
        dispatchIfTrusted(JsEvents.fcmToken(clean))
    }

    fun dispatchClientArrived(orderId: String) {
        val clean = orderId.trim()
        if (clean.isEmpty()) return
        dispatchIfTrusted(JsEvents.clientArrived(clean))
    }

    fun isShowingOrder(orderId: String): Boolean {
        val current = webView.url ?: return false
        if (!AllowedUrlPolicy.isInternal(current)) return false
        val uri = runCatching { Uri.parse(current) }.getOrNull() ?: return false
        if (uri.path != "/order-status" && uri.path != "/order-status.html") return false
        return uri.getQueryParameter("id") == orderId
    }

    fun loadInternalUrl(url: String) {
        val allowed = AllowedUrlPolicy.normalizedInternal(url) ?: return
        recovery.reset()
        beginLoad(allowed)
    }

    private fun beginLoad(allowed: String) {
        pageFailed = false
        explicitLoadPending = true
        lastTrustedUrl = allowed
        showSplash()
        errorPanel.visibility = View.GONE
        webView.visibility = View.VISIBLE
        armWatchdog()
        webView.loadUrl(allowed)
    }

    fun dispatchIfTrusted(script: String) {
        if (isDestroyed || isFinishing || pageFailed) return
        val current = webView.url ?: return
        if (!AllowedUrlPolicy.isInternal(current)) return
        webView.evaluateJavascript(script, null)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        rememberCurrentUrl()
        outState.putString(STATE_LAST_URL, lastTrustedUrl)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        foreground = false
        cancelWatchdog()
        AppVisibility.clear(this)
        if (::updateManager.isInitialized) updateManager.stop()
        if (::splashView.isInitialized) {
            handler.removeCallbacks(hideSplashRunnable)
            splashView.animate().cancel()
        }
        webView.stopLoading()
        webView.webViewClient = WebViewClient()
        webView.destroy()
        super.onDestroy()
    }
}
