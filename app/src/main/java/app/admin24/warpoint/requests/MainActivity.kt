package app.admin24.warpoint.requests

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Message
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.google.android.material.floatingactionbutton.FloatingActionButton

class MainActivity : AppCompatActivity() {

    private data class BrowserTab(
        val webView: WebView,
        var title: String = "Заявки",
        var url: String = "https://warpoint.admin24.app/tickets/tickets-list-page"
    )

    private lateinit var webContainer: FrameLayout
    private lateinit var errorView: View
    private lateinit var progressBar: ProgressBar
    private lateinit var urlSubtitle: TextView
    private lateinit var backButton: ImageButton
    private lateinit var tabsFab: FloatingActionButton
    private lateinit var refreshFab: FloatingActionButton

    private val allowedHost = "warpoint.admin24.app"
    private val startUrl = "https://warpoint.admin24.app/tickets/tickets-list-page"
    private val fallbackUrl = "https://warpoint.admin24.app/"

    private val desktopUserAgent =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private val viewportFixJs =
        "(function(){var m=document.querySelector('meta[name=\"viewport\"]');" +
            "if(m){m.setAttribute('content','width=1280,initial-scale=0.5,minimum-scale=0.25,maximum-scale=5.0,user-scalable=yes');}})();"

    private val tabs = mutableListOf<BrowserTab>()
    private var activeTabIndex = 0
    private var triedFallbackStart = false
    private var filePathCallback: ValueCallback<Array<Uri>>? = null

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val cb = filePathCallback
        filePathCallback = null
        if (cb == null) return@registerForActivityResult
        if (result.resultCode != Activity.RESULT_OK) {
            cb.onReceiveValue(null)
            return@registerForActivityResult
        }
        val data = result.data
        val clipData = data?.clipData
        val results: Array<Uri>? = when {
            clipData != null && clipData.itemCount > 0 -> {
                Array(clipData.itemCount) { i -> clipData.getItemAt(i).uri }
            }
            data?.data != null -> arrayOf(data.data!!)
            else -> null
        }
        cb.onReceiveValue(results)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val topBar: View = findViewById(R.id.topBar)
        webContainer = findViewById(R.id.webContainer)
        errorView = findViewById(R.id.errorView)
        progressBar = findViewById(R.id.progressBar)
        urlSubtitle = findViewById(R.id.urlSubtitle)
        backButton = findViewById(R.id.backButton)
        tabsFab = findViewById(R.id.tabsFab)
        refreshFab = findViewById(R.id.refreshFab)
        val retryButton: Button = findViewById(R.id.retryButton)

        ViewCompat.setOnApplyWindowInsetsListener(topBar) { view, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.updatePadding(top = systemBars.top)
            insets
        }

        ViewCompat.setOnApplyWindowInsetsListener(webContainer) { view, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.updatePadding(bottom = systemBars.bottom)
            insets
        }

        topBar.setOnLongClickListener {
            showEditUrlDialog()
            true
        }

        backButton.setOnClickListener {
            val current = getCurrentWebView() ?: return@setOnClickListener
            if (current.canGoBack()) {
                current.goBack()
            } else if (tabs.size > 1) {
                closeTab(activeTabIndex)
            }
        }

        tabsFab.setOnClickListener {
            showTabsDialog()
        }

        refreshFab.setOnClickListener {
            errorView.visibility = View.GONE
            getCurrentWebView()?.reload()
        }

        retryButton.setOnClickListener {
            errorView.visibility = View.GONE
            getCurrentWebView()?.loadUrl(startUrl)
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val current = getCurrentWebView()
                if (current != null && current.canGoBack()) {
                    current.goBack()
                } else if (tabs.size > 1) {
                    closeTab(activeTabIndex)
                } else {
                    finish()
                }
            }
        })

        openNewTab(startUrl, switchToTab = true)
    }

    private fun showEditUrlDialog() {
        val currentUrl = tabs.getOrNull(activeTabIndex)?.url ?: startUrl
        val input = EditText(this).apply {
            setText(currentUrl)
            setSelection(text.length)
            inputType = InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_CLASS_TEXT
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#9AA4B2"))
            hint = startUrl
        }

        val container = FrameLayout(this).apply {
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
            addView(input)
        }

        AlertDialog.Builder(this)
            .setTitle("Редактировать ссылку")
            .setView(container)
            .setPositiveButton("Открыть") { _, _ ->
                val normalized = normalizeUrl(input.text.toString())
                if (normalized != null && isAllowedUri(Uri.parse(normalized))) {
                    errorView.visibility = View.GONE
                    tabs.getOrNull(activeTabIndex)?.url = normalized
                    urlSubtitle.text = formatSubtitle(normalized)
                    getCurrentWebView()?.loadUrl(normalized)
                } else {
                    Toast.makeText(
                        this,
                        "Разрешены только ссылки https://$allowedHost",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
            .setNeutralButton("Стартовая") { _, _ ->
                errorView.visibility = View.GONE
                tabs.getOrNull(activeTabIndex)?.url = startUrl
                urlSubtitle.text = formatSubtitle(startUrl)
                getCurrentWebView()?.loadUrl(startUrl)
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun normalizeUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        return when {
            trimmed.startsWith("https://") || trimmed.startsWith("http://") -> trimmed
            trimmed.startsWith("/") -> "https://$allowedHost$trimmed"
            else -> "https://$trimmed"
        }
    }

    private fun getCurrentWebView(): WebView? {
        if (tabs.isEmpty() || activeTabIndex !in tabs.indices) return null
        return tabs[activeTabIndex].webView
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createConfiguredWebView(): WebView {
        val wv = WebView(this)
        wv.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        wv.setBackgroundColor(Color.parseColor("#121212"))

        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(wv, true)

        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
            userAgentString = desktopUserAgent
            loadWithOverviewMode = true
            useWideViewPort = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = false
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        }

        wv.setOnLongClickListener {
            val result = wv.hitTestResult
            val type = result.type
            if (type == WebView.HitTestResult.SRC_ANCHOR_TYPE ||
                type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE
            ) {
                val extra = result.extra
                if (!extra.isNullOrBlank()) {
                    val uri = Uri.parse(extra)
                    if (isAllowedUri(uri)) {
                        openNewTab(extra, switchToTab = true)
                        Toast.makeText(this, "Открыто в новой вкладке (${tabs.size})", Toast.LENGTH_SHORT).show()
                        return@setOnLongClickListener true
                    }
                }
            }
            false
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (view != getCurrentWebView()) return
                if (newProgress < 100) {
                    progressBar.visibility = View.VISIBLE
                    progressBar.progress = newProgress
                } else {
                    progressBar.visibility = View.GONE
                }
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                val tab = tabs.find { it.webView == view } ?: return
                if (!title.isNullOrBlank()) {
                    tab.title = title
                }
            }

            override fun onPermissionRequest(request: PermissionRequest?) {
                request?.grant(request.resources)
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                this@MainActivity.filePathCallback?.onReceiveValue(null)
                this@MainActivity.filePathCallback = filePathCallback
                val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    putExtra(
                        Intent.EXTRA_MIME_TYPES,
                        arrayOf("image/*", "video/*", "audio/*")
                    )
                }
                return try {
                    fileChooserLauncher.launch(Intent.createChooser(intent, "Выбрать медиа"))
                    true
                } catch (_: Exception) {
                    this@MainActivity.filePathCallback = null
                    false
                }
            }

            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?
            ): Boolean {
                val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                val tempWebView = WebView(this@MainActivity)
                tempWebView.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(v: WebView?, request: WebResourceRequest?): Boolean {
                        val url = request?.url?.toString() ?: return true
                        if (isAllowedUri(Uri.parse(url))) {
                            openNewTab(url, switchToTab = true)
                        }
                        tempWebView.destroy()
                        return true
                    }
                }
                transport.webView = tempWebView
                resultMsg.sendToTarget()
                return true
            }
        }

        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val uri = request?.url ?: return true
                return !isAllowedUri(uri)
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                val tab = tabs.find { it.webView == view }
                if (tab != null && !url.isNullOrBlank()) {
                    tab.url = url
                }
                if (view == getCurrentWebView()) {
                    errorView.visibility = View.GONE
                    urlSubtitle.text = formatSubtitle(url)
                    updateBackButtonState()
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                val tab = tabs.find { it.webView == view }
                if (tab != null && !url.isNullOrBlank()) {
                    tab.url = url
                }
                if (view == getCurrentWebView()) {
                    progressBar.visibility = View.GONE
                    urlSubtitle.text = formatSubtitle(url)
                    updateBackButtonState()
                }
                view?.evaluateJavascript(viewportFixJs, null)
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (request?.isForMainFrame == true && view == getCurrentWebView()) {
                    progressBar.visibility = View.GONE
                    val failingUrl = request.url?.toString().orEmpty()
                    if (!triedFallbackStart && failingUrl == startUrl) {
                        triedFallbackStart = true
                        view?.loadUrl(fallbackUrl)
                        return
                    }
                    errorView.visibility = View.VISIBLE
                }
            }
        }

        return wv
    }

    private fun openNewTab(url: String, switchToTab: Boolean) {
        val wv = createConfiguredWebView()
        val newTab = BrowserTab(webView = wv, title = "Вкладка ${tabs.size + 1}", url = url)
        tabs.add(newTab)
        webContainer.addView(wv, 0)
        wv.loadUrl(url)
        if (switchToTab) {
            switchToTab(tabs.lastIndex)
        } else {
            wv.visibility = View.GONE
        }
    }

    private fun switchToTab(index: Int) {
        if (index !in tabs.indices) return
        activeTabIndex = index
        for (i in tabs.indices) {
            tabs[i].webView.visibility = if (i == index) View.VISIBLE else View.GONE
        }
        val active = tabs[index]
        errorView.visibility = View.GONE
        urlSubtitle.text = formatSubtitle(active.url)
        updateBackButtonState()
    }

    private fun closeTab(index: Int) {
        if (tabs.size <= 1 || index !in tabs.indices) return
        val removed = tabs.removeAt(index)
        webContainer.removeView(removed.webView)
        removed.webView.destroy()
        val nextIndex = if (activeTabIndex >= tabs.size) tabs.lastIndex else activeTabIndex
        switchToTab(nextIndex)
    }

    private fun showTabsDialog() {
        val items = tabs.mapIndexed { idx, tab ->
            val prefix = if (idx == activeTabIndex) "● " else "○ "
            val shortPath = formatSubtitle(tab.url)
            "$prefix${tab.title}\n    $shortPath"
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("Открытые вкладки (${tabs.size})")
            .setItems(items) { _, which ->
                switchToTab(which)
            }
            .setPositiveButton("+ Новая") { _, _ ->
                openNewTab(startUrl, switchToTab = true)
            }
            .setNeutralButton("Закрыть текущую") { _, _ ->
                if (tabs.size > 1) {
                    closeTab(activeTabIndex)
                } else {
                    Toast.makeText(this, "Нельзя закрыть последнюю вкладку", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun updateBackButtonState() {
        val current = getCurrentWebView()
        val canBack = (current != null && current.canGoBack()) || tabs.size > 1
        backButton.isEnabled = canBack
        backButton.alpha = if (canBack) 1.0f else 0.35f
    }

    private fun formatSubtitle(url: String?): String {
        if (url.isNullOrBlank()) return "warpoint.admin24.app/tickets/tickets-list-page"
        val uri = Uri.parse(url)
        val path = uri.path.orEmpty().ifEmpty { "/" }
        return "${uri.host ?: allowedHost}$path"
    }

    private fun isAllowedUri(uri: Uri): Boolean {
        val scheme = uri.scheme?.lowercase()
        val host = uri.host?.lowercase()
        return scheme == "https" && host == allowedHost
    }

    override fun onDestroy() {
        filePathCallback?.onReceiveValue(null)
        filePathCallback = null
        for (tab in tabs) {
            tab.webView.destroy()
        }
        tabs.clear()
        super.onDestroy()
    }
}