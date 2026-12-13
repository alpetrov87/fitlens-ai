package com.fitlens.ai.winter.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.fitlens.ai.winter.data.*
import org.json.JSONObject
import java.util.UUID

/** Dedicated process and WebView profile. Garmin sign-in and MFA are handled by Garmin's page. */
class GarminWebWorkoutActivity : Activity() {
    private val callbacks = Handler(Looper.getMainLooper())
    private var web: WebView? = null
    private lateinit var status: TextView
    private lateinit var library: Button
    private lateinit var check: Button
    private lateinit var create: Button
    private lateinit var open: Button
    private lateinit var script: String
    private lateinit var reviewed: ChatWorkout
    private var operation: String? = null
    private var sessionReady = false
    private var pageReady = false
    private var mainFrameFailed = false
    private val ledger by lazy { getSharedPreferences("garmin_workout_attempts", MODE_PRIVATE) }
    private val key by lazy { workoutKey(reviewed.uploadBody()) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT < 28) { finish(); return }
        val raw = intent.getStringExtra(EXTRA_WORKOUT).orEmpty()
        reviewed = try { parseChatWorkout(raw) } catch (_: ChatWorkoutError) { finish(); return }
        if (!profileInitialized) {
            WebView.setDataDirectorySuffix("garmin_workout")
            profileInitialized = true
        }
        script = assets.open("garmin-workout-session.js").bufferedReader().use { it.readText() }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val inset = (resources.displayMetrics.density * 12).toInt()
            setPadding(inset, inset, inset, inset)
            ViewCompat.setOnApplyWindowInsetsListener(this) { view, windowInsets ->
                val bars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                view.setPadding(inset + bars.left, inset + bars.top, inset + bars.right, inset + bars.bottom)
                windowInsets
            }
        }
        status = TextView(this).apply { text = "Влез в Garmin Connect. Завърши проверката за сигурност в страницата на Garmin." }
        library = Button(this).apply {
            text = "Зареди библиотеката на Garmin"
            setOnClickListener { web?.loadUrl(GARMIN_WORKOUTS_PAGE) }
        }
        check = Button(this).apply {
            text = "Провери сесията"
            setOnClickListener { runBrowserOperation("probe") }
        }
        create = Button(this).apply {
            text = "Създай тренировка"
            setOnClickListener { confirmCreation() }
        }
        open = Button(this).apply {
            text = "Отвори в браузър"
            setOnClickListener { openBrowser() }
        }
        content.addView(status)
        content.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(library)
            addView(check)
            addView(create)
            addView(open)
        })
        web = WebView(this).also { view ->
            with(view.settings) {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                setSupportMultipleWindows(false)
                safeBrowsingEnabled = true
            }
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(view, false)
            view.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    if (!request.isForMainFrame || isGarminWebPage(request.url.toString())) return false
                    invalidatePage()
                    status.text = "Пренасочването не е налично тук. Продължи във външния браузър."
                    return true
                }

                override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                    invalidatePage()
                    mainFrameFailed = !isGarminWebPage(url)
                    if (mainFrameFailed) view.stopLoading()
                }

                override fun onPageFinished(view: WebView, url: String) {
                    pageReady = !mainFrameFailed && view.url == url && isGarminWorkoutPage(url)
                    renderActions()
                }

                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (request.isForMainFrame) markPageFailed("Страницата на Garmin не можа да се зареди.")
                }

                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                    if (request.isForMainFrame) {
                        markPageFailed("Garmin върна HTTP ${response.statusCode}. Опитай през външния браузър.")
                    }
                }

                override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                    handler.cancel()
                    markPageFailed("Неуспешна TLS проверка на страницата на Garmin.")
                }

                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    invalidatePage()
                    (view.parent as? android.view.ViewGroup)?.removeView(view)
                    web = null
                    view.destroy()
                    status.text = "Страницата на Garmin беше прекъсната. Провери библиотеката във външния браузър."
                    return true
                }
            }
        }
        content.addView(web, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(content)
        showPriorAttempt()
        renderActions()
        web?.loadUrl(GARMIN_WORKOUTS_PAGE)
    }

    private fun markPageFailed(message: String) {
        mainFrameFailed = true
        invalidatePage()
        status.text = message
        if (ledger.contains(key)) showPriorAttempt()
    }

    private fun invalidatePage() {
        pageReady = false
        sessionReady = false
        if (operation != null) {
            operation = null
            callbacks.removeCallbacksAndMessages(null)
            status.text = "Страницата се промени. Провери библиотеката на Garmin преди нов опит."
        }
        renderActions()
    }

    private fun renderActions() {
        val prior = ledger.getString(key, null)
        check.isEnabled = pageReady && operation == null && prior == null
        create.isEnabled = check.isEnabled && sessionReady
        open.isEnabled = operation == null
        library.isEnabled = operation == null
    }

    private fun showPriorAttempt() {
        val prior = ledger.getString(key, null)
        when {
            prior == PENDING -> status.text = "Предишното създаване е с неясен резултат. Провери библиотеката на Garmin. Повторно качване е изключено."
            prior != null -> status.text = "Garmin върна ID $prior за тази тренировка. Отвори я, за да провериш стъпките."
        }
    }

    private fun confirmCreation() {
        AlertDialog.Builder(this).setTitle("Създай в Garmin Connect")
            .setMessage("Да се създаде ли „${reviewed.name}“ в Garmin акаунта, в който влезе на тази страница?")
            .setNegativeButton("Отказ", null)
            .setPositiveButton("Потвърди") { _, _ -> runBrowserOperation("create") }
            .show()
    }

    private fun runBrowserOperation(action: String) {
        val view = web ?: return
        if (!pageReady || operation != null || !isGarminWorkoutPage(view.url.orEmpty()) || ledger.contains(key)) return
        if (action == "create") {
            if (!sessionReady) return
            // Reserve before crossing the async WebView boundary. A restart cannot resend an uncertain POST.
            if (!ledger.edit().putString(key, PENDING).commit()) {
                status.text = "Опитът не можа да се запише. Тренировката не е изпратена."
                return
            }
        }
        val slot = JSONObject.quote("fitlens_" + UUID.randomUUID().toString().replace("-", ""))
        operation = slot
        status.text = if (action == "create") "Изпращане към Garmin…" else "Проверка на сесията…"
        renderActions()
        val payload = if (action == "create") reviewed.garminWebPayload().toString() else ""
        val start = "($script)($slot,${JSONObject.quote(action)},${JSONObject.quote(payload)})"
        view.evaluateJavascript(start) { started ->
            if (operation != slot) return@evaluateJavascript
            if (started == "true") poll(view, slot, action, 0)
            else complete(action, if (action == "create") "uncertain" else "unavailable", null)
        }
    }

    private fun poll(view: WebView, slot: String, action: String, attempt: Int) {
        callbacks.postDelayed({
            if (operation != slot) return@postDelayed
            if (!isGarminWorkoutPage(view.url.orEmpty()) || attempt >= 44) {
                complete(action, if (action == "create") "uncertain" else "unavailable", null)
                return@postDelayed
            }
            view.evaluateJavascript("""
                (()=>{if(location.origin!=="$GARMIN_CONNECT" || !/^\/app\/workouts\/?$/.test(location.pathname))return null;
                const r=window[$slot]; if(r)delete window[$slot]; return r||null;})()
            """.trimIndent()) { raw ->
                if (operation == slot) {
                    val result = raw?.let { runCatching { JSONObject(it) }.getOrNull() }
                    if (result == null) poll(view, slot, action, attempt + 1)
                    else complete(action, result.optString("state"), garminWorkoutId(result.optString("id")),
                        result.optInt("http").takeIf { it in 100..599 })
                }
            }
        }, 500)
    }

    private fun complete(action: String, state: String, id: String?, http: Int? = null) {
        operation = null
        if (action == "create") {
            if (id != null && state in setOf("created", "verified")) ledger.edit().putString(key, id).commit()
            if (state in setOf("session", "rejected", "unavailable")) ledger.edit().remove(key).commit()
        }
        sessionReady = state in setOf("ready", "rejected")
        val message = when (state) {
            "ready" -> "Сесията е активна. Прегледай „${reviewed.name}“ и потвърди създаването."
            "session" -> "Garmin отказа достъп. Влез отново и завърши проверката на Garmin."
            "rejected" -> "Garmin отхвърли тренировката. Провери спорта и упражненията."
            "verified" -> "Тренировката е създадена и проверена. ID $id. Изпрати я към часовника от Garmin Connect."
            "created" -> "Garmin върна ID $id. Отвори тренировката, за да провериш стъпките."
            "unavailable" -> "Garmin не потвърди достъп. Завърши входа и MFA, или отвори Garmin във външния браузър."
            else -> "Резултатът е неясен. Провери библиотеката на Garmin. Повторно качване е изключено."
        }
        status.text = if (http == null) message else "$message (HTTP $http)"
        renderActions()
    }

    private fun openBrowser() {
        val id = ledger.getString(key, null)?.let(::garminWorkoutId)
        val url = if (id == null) GARMIN_WORKOUTS_PAGE else "$GARMIN_CONNECT/app/workout/$id"
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: ActivityNotFoundException) {
            status.text = "Няма приложение за отваряне на Garmin Connect."
        }
    }

    override fun onDestroy() {
        callbacks.removeCallbacksAndMessages(null)
        operation = null
        web?.let {
            (it.parent as? android.view.ViewGroup)?.removeView(it)
            it.stopLoading()
            it.destroy()
        }
        web = null
        super.onDestroy()
    }

    companion object {
        internal const val EXTRA_WORKOUT = "garmin.reviewedWorkout"
        private const val PENDING = "pending"
        private var profileInitialized = false
    }
}
