package ir.farshad.jibino
import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.os.*
import android.provider.Telephony
import android.provider.Settings
import android.net.Uri
import android.webkit.*
import android.widget.Toast
import androidx.fragment.app.FragmentActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.app.*
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import android.graphics.drawable.ColorDrawable
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import android.graphics.BitmapFactory
import android.graphics.Color
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : FragmentActivity() {
    private lateinit var web: WebView
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var insetTopPx = 0
    private var insetBottomPx = 0
    private fun pushInsetsToWeb() {
        if (!::web.isInitialized) return
        val d = resources.displayMetrics.density
        val top = (insetTopPx / d).toInt()
        val bottom = (insetBottomPx / d).toInt()
        web.evaluateJavascript(
            "document.documentElement.style.setProperty('--nat-top','${top}px');" +
            "document.documentElement.style.setProperty('--nat-bottom','${bottom}px');", null)
    }
    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        // فاصله امن واقعی گوشی: هدر زیر نوار وضعیت و منو بالای دکمه‌های سیستمی، بدون نوار سفید
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.setBackgroundDrawable(ColorDrawable(Color.rgb(3, 11, 24)))
        @Suppress("DEPRECATION") window.statusBarColor = Color.rgb(3, 11, 24)
        @Suppress("DEPRECATION") window.navigationBarColor = Color.rgb(3, 11, 24)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        web = WebView(this)
        web.setBackgroundColor(Color.rgb(3, 11, 24))
        ViewCompat.setOnApplyWindowInsetsListener(web) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            insetTopPx = bars.top
            insetBottomPx = bars.bottom
            pushInsetsToWeb()
            insets
        }
        web.settings.apply {
            javaScriptEnabled = true; domStorageEnabled = true; databaseEnabled = true
            allowFileAccess = true; allowContentAccess = true
            setSupportZoom(false); builtInZoomControls = false; displayZoomControls = false
            mediaPlaybackRequiresUserGesture = false
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(v: WebView?, cb: ValueCallback<Array<Uri>>?, params: FileChooserParams?): Boolean {
                fileCallback?.onReceiveValue(null); fileCallback = cb
                return try {
                    @Suppress("DEPRECATION") val intent=params?.createIntent() ?: return false; startActivityForResult(intent, 42); true
                } catch (e: Exception) { fileCallback = null; false }
            }
        }
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(v: WebView?, url: String?) {
                pushInsetsToWeb()
                drainQueue(); drainNativeActions()
                if (intent?.getBooleanExtra("open_pending", false) == true) openPendingInWeb()
                if (intent?.getBooleanExtra("open_life", false) == true) openLifeInWeb()
            }
        }
        web.addJavascriptInterface(Bridge(), "JibinoNative")
        setContentView(web)
        if (s == null) web.loadUrl("file:///android_asset/index.html")
    }
    @Deprecated("Deprecated") override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req == 42) {
            val uris = if (res == RESULT_OK && data?.data != null) arrayOf(data.data!!) else null
            fileCallback?.onReceiveValue(uris); fileCallback = null
        }
    }
    override fun onRequestPermissionsResult(req: Int, perms: Array<out String>, grants: IntArray) {
        super.onRequestPermissionsResult(req, perms, grants)
        if (::web.isInitialized) web.evaluateJavascript("window.paintPermStatus && paintPermStatus();", null)
    }
    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i); setIntent(i); drainQueue(); drainNativeActions()
        if (i.getBooleanExtra("open_pending", false)) openPendingInWeb()
        if (i.getBooleanExtra("open_life", false)) openLifeInWeb()
    }
    override fun onResume() { super.onResume(); if (::web.isInitialized) { drainQueue(); drainNativeActions() } }
    private fun drainNativeActions() {
        if (!::web.isInitialized) return
        web.postDelayed({ web.evaluateJavascript("window.__jibinoNativeActions && window.__jibinoNativeActions();", null) }, 250)
    }
    private fun openLifeInWeb() {
        if (!::web.isInitialized) return
        web.postDelayed({ web.evaluateJavascript("window.__jibinoOpenLife && window.__jibinoOpenLife();", null) }, 450)
    }
    private fun openPendingInWeb() {
        if (!::web.isInitialized) return
        web.postDelayed({
            web.evaluateJavascript("window.__jibinoOpenPending && window.__jibinoOpenPending();", null)
        }, 450)
    }
    private fun requestPerms() {
        val need = mutableListOf<String>()
        for (p in listOf(Manifest.permission.RECEIVE_SMS))
            if (ContextCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED) need.add(p)
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.POST_NOTIFICATIONS)
        if (need.isEmpty()) return
        val prefs = getSharedPreferences("jibino_perm", MODE_PRIVATE)
        val asked = prefs.getBoolean("asked", false)
        val permanent = asked && need.any { !ActivityCompat.shouldShowRequestPermissionRationale(this, it) }
        if (permanent) {
            try { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + packageName))) } catch (e: Exception) {}
            Toast.makeText(this, "اجازه پیامک رو از تنظیمات برنامه روشن کن", Toast.LENGTH_LONG).show()
        } else {
            prefs.edit().putBoolean("asked", true).apply()
            ActivityCompat.requestPermissions(this, need.toTypedArray(), 7)
        }
    }
    private fun drainQueue() {
        val prefs = getSharedPreferences("jibino_queue", MODE_PRIVATE)
        val raw = prefs.getString("pending", "[]") ?: "[]"
        if (raw == "[]" || !::web.isInitialized) return
        val arr = JSONArray(raw)
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val hash = o.optString("hash")
            val js = "window.__jibinoSms ? window.__jibinoSms(${JSONObject.quote(o.optString("body"))},${JSONObject.quote(o.optString("sender"))},${o.optLong("receivedAt", System.currentTimeMillis())}) : false;"
            web.post {
                web.evaluateJavascript(js) { value ->
                    if (value == "true") {
                        val p2 = getSharedPreferences("jibino_queue", MODE_PRIVATE)
                        val cur = JSONArray(p2.getString("pending", "[]"))
                        val next = JSONArray()
                        for (j in 0 until cur.length()) {
                            val item = cur.getJSONObject(j)
                            if (item.optString("hash") != hash) next.put(item)
                        }
                        p2.edit().putString("pending", next.toString()).apply()
                    }
                }
            }
        }
    }
    inner class Bridge {
        @JavascriptInterface fun requestPermissions() { runOnUiThread { requestPerms() } }
        @JavascriptInterface fun permissionStatus(): String {
            val sms = ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED
            val notif = Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            val pm = getSystemService(PowerManager::class.java)
            val battery = pm?.isIgnoringBatteryOptimizations(packageName) == true
            return "sms=" + (if (sms) 1 else 0) + ",notif=" + (if (notif) 1 else 0) + ",battery=" + (if (battery) 1 else 0)
        }
        @JavascriptInterface fun openBatterySettings() {
            runOnUiThread {
                try {
                    startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + packageName)))
                } catch (e: Exception) {
                    try { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                    catch (e2: Exception) {
                        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + packageName)))
                    }
                }
            }
        }
        @JavascriptInterface fun toast(msg: String) { runOnUiThread { Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show() } }
        @JavascriptInterface fun fingerprint() {
            runOnUiThread {
                val can = BiometricManager.from(this@MainActivity).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK)
                if (can != BiometricManager.BIOMETRIC_SUCCESS) { web.evaluateJavascript("window.__jibinoBio && window.__jibinoBio(false)", null); return@runOnUiThread }
                val prompt = BiometricPrompt(this@MainActivity, ContextCompat.getMainExecutor(this@MainActivity),
                    object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult) {
                            web.evaluateJavascript("window.__jibinoBio && window.__jibinoBio(true)", null)
                        }
                        override fun onAuthenticationError(c: Int, e: CharSequence) {
                            web.evaluateJavascript("window.__jibinoBio && window.__jibinoBio(false)", null)
                        }
                    })
                prompt.authenticate(BiometricPrompt.PromptInfo.Builder().setTitle("Jibino")
                    .setSubtitle("اثر انگشت").setNegativeButtonText("انصراف").build())
            }
        }

        @JavascriptInterface fun notify(title: String, body: String) { ReminderReceiver.show(this@MainActivity, title, body) }
        @JavascriptInterface fun notifyLife(payload: String) { LifeNotifications.showPayload(this@MainActivity, payload) }
        @JavascriptInterface fun syncLifeReminders(payload: String) { LifeNotifications.sync(this@MainActivity, payload) }
        @JavascriptInterface fun peekNativeActions(): String = LifeNotifications.peekActions(this@MainActivity)
        @JavascriptInterface fun ackNativeActions(ids: String) { LifeNotifications.ackActions(this@MainActivity, ids) }
        @JavascriptInterface fun updatePendingNotification(payload: String) {
            PendingNotification.syncFromWeb(this@MainActivity, payload)
        }
        @JavascriptInterface fun scheduleReminder(id: String, whenMs: Long, title: String, body: String) {
            val am = getSystemService(AlarmManager::class.java)
            val pi = PendingIntent.getBroadcast(this@MainActivity, id.hashCode(),
                Intent(this@MainActivity, ReminderReceiver::class.java).putExtra("title", title).putExtra("body", body),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            try {
                if (Build.VERSION.SDK_INT >= 31 && am.canScheduleExactAlarms())
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, whenMs, pi)
                else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, whenMs, pi)
            } catch (e: Exception) {
                try { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, whenMs, pi) } catch (e2: Exception) {}
            }
        }
        @JavascriptInterface fun cancelReminder(id: String) {
            val am = getSystemService(AlarmManager::class.java)
            val pi = PendingIntent.getBroadcast(this@MainActivity, id.hashCode(),
                Intent(this@MainActivity, ReminderReceiver::class.java),
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
            if (pi != null) { try { am.cancel(pi) } catch (e: Exception) {}; pi.cancel() }
        }
        @JavascriptInterface fun shareBackup(text: String) {
            runOnUiThread {
                val i = Intent(Intent.ACTION_SEND).apply { type = "application/json"
                    putExtra(Intent.EXTRA_TEXT, text); putExtra(Intent.EXTRA_SUBJECT, "jibino-backup.json") }
                startActivity(Intent.createChooser(i, "پشتیبان Jibino"))
            }
        }
    }
    @Deprecated("Deprecated") override fun onBackPressed() {
        if (::web.isInitialized && web.canGoBack()) web.goBack() else super.onBackPressed()
    }
}

object SmsQueue {
    fun enqueue(ctx: Context, sender: String, body: String, receivedAt: Long = System.currentTimeMillis()): Boolean {
        val prefs = ctx.getSharedPreferences("jibino_queue", Context.MODE_PRIVATE)
        val day = receivedAt / 86400000L
        val hash = MessageDigest.getInstance("SHA-256").digest("$sender|$body|$day".toByteArray())
            .joinToString("") { "%02x".format(it) }
        val seen = prefs.getStringSet("seen", mutableSetOf())!!.toMutableSet()
        if (hash in seen) return false
        seen.add(hash); if (seen.size > 500) seen.remove(seen.first())
        val arr = JSONArray(prefs.getString("pending", "[]"))
        arr.put(JSONObject().put("sender", sender).put("body", body).put("hash", hash).put("receivedAt", receivedAt))
        prefs.edit().putString("pending", arr.toString()).putStringSet("seen", seen).apply()
        return true
    }
}

class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val msgs = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        val bySender = msgs.groupBy { it.originatingAddress ?: "" }
        for ((sender, parts) in bySender) {
            val body = parts.joinToString("") { it.messageBody ?: "" }
            if (!looksBank(sender, body)) continue
            val receivedAt = parts.maxOfOrNull { it.timestampMillis }?.takeIf { it > 0 }
                ?: System.currentTimeMillis()
            if (SmsQueue.enqueue(ctx, sender, body, receivedAt))
                PendingNotification.addFromSms(ctx, body, receivedAt)
        }
    }
    private fun looksBank(sender: String, body: String): Boolean {
        var s = sender.replace(" ", "").replace("-", "")
        if (s.startsWith("+98")) s = s.removePrefix("+98")
        else if (s.startsWith("0098")) s = s.removePrefix("0098")
        else if (s.startsWith("98") && listOf("9","1000","2000","3000","5000").any { s.substring(2).startsWith(it) }) s = s.substring(2)
        if (s.length == 10 && s.startsWith("9")) s = "0" + s
        val digits = s.filter { it.isDigit() }
        val official = !s.startsWith("09") && (
            listOf("3000","2000","1000","5000","9000").any { s.startsWith(it) } ||
            (digits.length in 3..6 && digits == s) ||
            listOf("blu","bank","pasargad","tejarat","saderat","melli","shahr","mehr","qbank","q-bank")
                .any { s.contains(it, true) } ||
            listOf("بانک","بلوبانک","کیوبانک","ملی","مهر","شهر","تجارت","صادرات","پاسارگاد")
                .any { sender.contains(it) })
        val money = listOf("برداشت","واریز","خرید","پرداخت","انتقال","موجودی","بستانکار","بدهکار",
            "کسر شد","برگشت وجه","ساتنا","پایا","شبا","حواله","دریافت","شارژ حساب","مبلغ")
            .any { body.contains(it) }
        val otp = listOf("رمز یکبار","رمز یک‌بار","کد تایید","کد تأیید","کد امنیتی")
            .any { body.contains(it) }
        return official && money && !(otp && !listOf("برداشت","واریز","خرید","بستانکار","بدهکار").any { body.contains(it) })
    }
}

object PendingNotification {
    private const val NOTIF_ID = 2401
    private const val GROUP_KEY = "ir.farshad.jibino.pending"
    private const val PREFS = "jibino_pending_notif"

    private fun faDigits(x: String): String = x
        .replace('۰','0').replace('۱','1').replace('۲','2').replace('۳','3').replace('۴','4')
        .replace('۵','5').replace('۶','6').replace('۷','7').replace('۸','8').replace('۹','9')
        .replace('٠','0').replace('١','1').replace('٢','2').replace('٣','3').replace('٤','4')
        .replace('٥','5').replace('٦','6').replace('٧','7').replace('٨','8').replace('٩','9')
        .replace("٬", ",")

    private fun clock(ts: Long): String =
        SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(ts))

    private fun smsClock(body: String, receivedAt: Long): Long {
        val m = Regex("""(?:^|\s)([0-2]?\d):([0-5]\d)(?::([0-5]\d))?(?=\s|$)""")
            .find(faDigits(body)) ?: return receivedAt
        val cal = java.util.Calendar.getInstance().apply {
            timeInMillis = receivedAt
            set(java.util.Calendar.HOUR_OF_DAY, m.groupValues[1].toInt())
            set(java.util.Calendar.MINUTE, m.groupValues[2].toInt())
            set(java.util.Calendar.SECOND, m.groupValues[3].toIntOrNull() ?: 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }

    private fun lineFromSms(body: String, receivedAt: Long): String {
        val text = faDigits(body)
        val income = listOf("واریز", "دریافت", "شارژ حساب", "بستانکار", "برگشت وجه", "ساتنا ورودی", "پایا ورودی").any { text.contains(it) } && !listOf("بدهکار","کسر شد").any { text.contains(it) }
        val bank = when {
            text.contains("بلوبانک") || text.contains("blu", true) -> "بلوبانک"
            text.contains("مهر") -> "بانک مهر ایران"
            text.contains("شهر") -> "بانک شهر"
            text.contains("صادرات") -> "بانک صادرات"
            text.contains("ملی") -> "بانک ملی"
            text.contains("پاسارگاد") -> "بانک پاسارگاد"
            text.contains("تجارت") -> "بانک تجارت"
            text.contains("کیوبانک") -> "کیوبانک"
            else -> "بانک"
        }
        val m = Regex("""(?:واریز|برداشت|خرید|انتقال|پرداخت|مبلغ|بستانکار|بدهکار|کسر شد|برگشت وجه|ساتنا|پایا)[^\d]{0,24}([\d,]{4,})\s*(ریال|تومان)?""")
            .find(text)
        val amount = m?.let {
            val raw = it.groupValues[1].replace(",", "").toLongOrNull() ?: 0L
            if (it.groupValues[2] == "ریال") raw / 10 else raw
        } ?: 0L
        val amountText = if (amount > 0)
            NumberFormat.getNumberInstance(Locale.US).format(amount) + " تومان"
        else "تراکنش جدید"
        return (if (income) "واریز " else "برداشت ") + amountText + " • " + bank +
            " • " + clock(smsClock(body, receivedAt))
    }

    fun addFromSms(ctx: Context, body: String, receivedAt: Long) {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val lines = try { JSONArray(prefs.getString("lines", "[]")) } catch (e: Exception) { JSONArray() }
        val next = JSONArray()
        next.put(lineFromSms(body, receivedAt))
        for (i in 0 until minOf(lines.length(), 4)) next.put(lines.optString(i))
        val count = prefs.getInt("count", 0) + 1
        prefs.edit().putInt("count", count).putString("lines", next.toString())
            .putLong("latestTs", smsClock(body, receivedAt)).apply()
        show(ctx, count, next, smsClock(body, receivedAt))
    }

    fun syncFromWeb(ctx: Context, payload: String) {
        try {
            val o = JSONObject(payload)
            val count = o.optInt("count", 0)
            val lines = o.optJSONArray("lines") ?: JSONArray()
            val latest = o.optLong("latestTs", System.currentTimeMillis())
            val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            prefs.edit().putInt("count", count).putString("lines", lines.toString())
                .putLong("latestTs", latest).apply()
            if (count <= 0) {
                ctx.getSystemService(NotificationManager::class.java).cancel(NOTIF_ID)
            } else show(ctx, count, lines, latest)
        } catch (e: Exception) { }
    }

    fun dismiss(ctx: Context) {
        ctx.getSystemService(NotificationManager::class.java).cancel(NOTIF_ID)
    }

    private fun show(ctx: Context, count: Int, lines: JSONArray, latestTs: Long) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(
            NotificationChannel("jibino_tx", "تراکنش‌های Jibino", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "تراکنش‌های بانکی منتظر دسته‌بندی"
                enableVibration(true)
            })
        val open = PendingIntent.getActivity(ctx, 2401,
            Intent(ctx, MainActivity::class.java)
                .putExtra("open_pending", true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        fun action(code: Int, label: String, act: String): NotificationCompat.Action {
            val pi = PendingIntent.getBroadcast(ctx, code,
                Intent(ctx, NotifActionReceiver::class.java).putExtra("action", act),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            return NotificationCompat.Action(0, label, pi)
        }
        val inbox = NotificationCompat.InboxStyle()
            .setBigContentTitle("$count تراکنش منتظر دسته‌بندی")
            .setSummaryText("جیبینو")
        for (i in 0 until minOf(lines.length(), 5)) inbox.addLine(lines.optString(i))
        if (count > 5) inbox.addLine("و ${count - 5} تراکنش دیگه…")
        val latestLine = if (lines.length() > 0) lines.optString(0) else "برای دسته‌بندی بزن روش"
        val large = try {
            BitmapFactory.decodeResource(ctx.resources, R.mipmap.ic_launcher)
        } catch (e: Exception) { null }
        val n = NotificationCompat.Builder(ctx, "jibino_tx")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setLargeIcon(large)
            .setContentTitle("$count تراکنش منتظر دسته‌بندی")
            .setContentText(latestLine)
            .setSubText("جیبینو")
            .setStyle(inbox)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setGroup(GROUP_KEY)
            .setGroupSummary(true)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_SUMMARY)
            .setNumber(count)
            .setWhen(latestTs)
            .setShowWhen(true)
            .setColor(Color.rgb(4, 92, 68))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .addAction(action(2402, "دسته‌بندی کن", "open_pending"))
            .addAction(action(2403, "بعداً", "dismiss_pending"))
            .build()
        try { nm.notify(NOTIF_ID, n) } catch (e: SecurityException) { }
    }
}

class NotifActionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.getStringExtra("action")) {
            "dismiss_pending" -> PendingNotification.dismiss(ctx)
            "life_complete" -> LifeNotifications.complete(ctx, intent.getStringExtra("alarmId") ?: "")
            "life_snooze" -> LifeNotifications.snooze(ctx, intent.getStringExtra("alarmId") ?: "")
            else -> ctx.startActivity(Intent(ctx, MainActivity::class.java)
                .putExtra("open_pending", true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP))
        }
    }
}

object LifeNotifications {
    private const val PREFS = "jibino_life_notif"
    private const val CHANNEL = "jibino_remind"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun payloads(ctx: Context): JSONObject =
        try { JSONObject(prefs(ctx).getString("payloads", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }
    private fun savePayloads(ctx: Context, map: JSONObject) {
        prefs(ctx).edit().putString("payloads", map.toString()).apply()
    }
    private fun alarmIntent(ctx: Context, alarmId: String): PendingIntent =
        PendingIntent.getBroadcast(ctx, alarmId.hashCode(),
            Intent(ctx, ReminderReceiver::class.java).putExtra("alarmId", alarmId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    private fun schedule(ctx: Context, payload: JSONObject) {
        val alarmId = payload.optString("alarmId"); if (alarmId.isEmpty()) return
        val whenMs = payload.optLong("whenMs", 0L); if (whenMs <= System.currentTimeMillis()) return
        val am = ctx.getSystemService(AlarmManager::class.java)
        try {
            if (Build.VERSION.SDK_INT >= 31 && am.canScheduleExactAlarms())
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, whenMs, alarmIntent(ctx, alarmId))
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, whenMs, alarmIntent(ctx, alarmId))
        } catch (e: Exception) {
            try { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, whenMs, alarmIntent(ctx, alarmId)) } catch (e2: Exception) {}
        }
    }
    private fun cancelAlarm(ctx: Context, alarmId: String) {
        if (alarmId.isEmpty()) return
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(ctx, alarmId.hashCode(),
            Intent(ctx, ReminderReceiver::class.java),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
        if (pi != null) { try { am.cancel(pi) } catch (e: Exception) {}; pi.cancel() }
    }
    private fun notificationId(occurrence: String): Int =
        310000 + (occurrence.hashCode() and 0x3ffff)

    fun sync(ctx: Context, payload: String) {
        try {
            val incoming = JSONArray(payload)
            val old = payloads(ctx)
            val next = JSONObject()
            val keep = mutableSetOf<String>()
            for (i in 0 until incoming.length()) {
                val item = incoming.optJSONObject(i) ?: continue
                val id = item.optString("alarmId"); if (id.isEmpty()) continue
                keep.add(id); next.put(id, item)
            }
            val processed = prefs(ctx).getStringSet("processed", emptySet()) ?: emptySet()
            val oldKeys = old.keys()
            while (oldKeys.hasNext()) {
                val id = oldKeys.next()
                val oldPayload = old.optJSONObject(id)
                val occurrence = oldPayload?.optString("occurrence") ?: ""
                if (id !in keep) {
                    // A snooze chosen from the notification survives an app-open resync,
                    // unless that occurrence was already completed.
                    if (id.endsWith("-snooze") && occurrence !in processed) {
                        next.put(id, oldPayload)
                    } else cancelAlarm(ctx, id)
                }
            }
            savePayloads(ctx, next)
            val keys = next.keys()
            while (keys.hasNext()) next.optJSONObject(keys.next())?.let { schedule(ctx, it) }
        } catch (e: Exception) {}
    }

    fun showPayload(ctx: Context, payload: String) {
        try {
            val item = JSONObject(payload)
            val map = payloads(ctx); map.put(item.optString("alarmId"), item); savePayloads(ctx, map)
            show(ctx, item)
        } catch (e: Exception) {}
    }

    fun rescheduleAll(ctx: Context) {
        val map = payloads(ctx)
        val keys = map.keys()
        while (keys.hasNext()) map.optJSONObject(keys.next())?.let { schedule(ctx, it) }
    }

    fun showByAlarmId(ctx: Context, alarmId: String) {
        val item = payloads(ctx).optJSONObject(alarmId) ?: return
        val processed = prefs(ctx).getStringSet("processed", emptySet()) ?: emptySet()
        if (item.optString("occurrence") in processed) return
        show(ctx, item)
    }

    private fun relativeTitle(dueMs: Long): String {
        val due = java.util.Calendar.getInstance().apply { timeInMillis = dueMs }
        val today = java.util.Calendar.getInstance()
        fun dayStart(c: java.util.Calendar): Long = (c.clone() as java.util.Calendar).apply {
            set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
        val days = Math.round((dayStart(due) - dayStart(today)) / 86400000.0).toInt()
        return when {
            days < 0 -> "Jibino — سررسید گذشته"
            days == 0 -> "Jibino — امروز سررسیده"
            days == 1 -> "Jibino — فردا سررسیده"
            else -> "Jibino — سررسید نزدیک"
        }
    }
    private fun relativeWord(dueMs: Long): String {
        val title = relativeTitle(dueMs)
        return when {
            title.contains("گذشته") -> "گذشته"
            title.contains("امروز") -> "امروز"
            title.contains("فردا") -> "فردا"
            else -> "سررسید"
        }
    }

    private fun show(ctx: Context, payload: JSONObject) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "یادآوری‌های Jibino", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "سررسید وام، بدهی، طلب و یادآوری"
                enableVibration(true)
            })
        val alarmId = payload.optString("alarmId")
        val occurrence = payload.optString("occurrence")
        val dueMs = payload.optLong("dueMs", System.currentTimeMillis())
        val body = payload.optString("label") + " • " + relativeWord(dueMs) + " " + payload.optString("dateLabel")
        val open = PendingIntent.getActivity(ctx, notificationId(occurrence),
            Intent(ctx, MainActivity::class.java).putExtra("open_life", true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        fun action(code: Int, label: String, act: String): NotificationCompat.Action {
            val pi = PendingIntent.getBroadcast(ctx, code,
                Intent(ctx, NotifActionReceiver::class.java)
                    .putExtra("action", act).putExtra("alarmId", alarmId),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            return NotificationCompat.Action(0, label, pi)
        }
        val large = try { BitmapFactory.decodeResource(ctx.resources, R.mipmap.ic_launcher) } catch (e: Exception) { null }
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setLargeIcon(large)
            .setContentTitle(relativeTitle(dueMs))
            .setContentText(body)
            .setSubText("جیبینو")
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            .setColor(Color.rgb(245, 197, 66))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .addAction(action(notificationId(occurrence) + 1,
                payload.optString("actionLabel", "انجام شد"), "life_complete"))
            .addAction(action(notificationId(occurrence) + 2,
                "بعداً یادآوری کن", "life_snooze"))
            .build()
        try { nm.notify(notificationId(occurrence), n) } catch (e: SecurityException) {}
    }

    fun complete(ctx: Context, alarmId: String) {
        val map = payloads(ctx)
        val payload = map.optJSONObject(alarmId) ?: return
        val occurrence = payload.optString("occurrence")
        val p = prefs(ctx)
        val processed = (p.getStringSet("processed", emptySet()) ?: emptySet()).toMutableSet()
        ctx.getSystemService(NotificationManager::class.java).cancel(notificationId(occurrence))
        if (occurrence in processed) return
        processed.add(occurrence)
        val queue = try { JSONArray(p.getString("queue", "[]")) } catch (e: Exception) { JSONArray() }
        queue.put(JSONObject()
            .put("actionId", occurrence)
            .put("action", "complete")
            .put("payload", JSONObject()
                .put("actionKind", payload.optString("actionKind"))
                .put("id", payload.optLong("id"))
                .put("occurrence", occurrence)))
        p.edit().putStringSet("processed", processed).putString("queue", queue.toString()).apply()

        val alarmIds = payload.optJSONArray("alarmIds") ?: JSONArray()
        for (i in 0 until alarmIds.length()) {
            val id = alarmIds.optString(i); cancelAlarm(ctx, id); map.remove(id)
        }
        val snoozeId = "$occurrence-snooze"; cancelAlarm(ctx, snoozeId); map.remove(snoozeId)
        map.remove(alarmId)

        val next = payload.optJSONObject("next")
        val nextAlarms = next?.optJSONArray("alarms")
        if (nextAlarms != null) {
            for (i in 0 until nextAlarms.length()) {
                val item = nextAlarms.optJSONObject(i) ?: continue
                map.put(item.optString("alarmId"), item); schedule(ctx, item)
            }
        }
        savePayloads(ctx, map)
    }

    fun snooze(ctx: Context, alarmId: String) {
        val map = payloads(ctx)
        val payload = map.optJSONObject(alarmId) ?: return
        val occurrence = payload.optString("occurrence")
        val processed = prefs(ctx).getStringSet("processed", emptySet()) ?: emptySet()
        ctx.getSystemService(NotificationManager::class.java).cancel(notificationId(occurrence))
        if (occurrence in processed) return
        val copy = JSONObject(payload.toString())
        val snoozeId = "$occurrence-snooze"
        copy.put("alarmId", snoozeId)
        copy.put("whenMs", System.currentTimeMillis() + 2L * 60L * 60L * 1000L)
        val ids = copy.optJSONArray("alarmIds") ?: JSONArray()
        var hasSnooze = false
        for (i in 0 until ids.length()) if (ids.optString(i) == snoozeId) hasSnooze = true
        if (!hasSnooze) ids.put(snoozeId)
        copy.put("alarmIds", ids)
        map.put(snoozeId, copy); savePayloads(ctx, map); schedule(ctx, copy)
    }

    fun peekActions(ctx: Context): String = prefs(ctx).getString("queue", "[]") ?: "[]"

    fun ackActions(ctx: Context, idsJson: String) {
        try {
            val ids = JSONArray(idsJson)
            val done = mutableSetOf<String>()
            for (i in 0 until ids.length()) done.add(ids.optString(i))
            val queue = JSONArray(peekActions(ctx))
            val next = JSONArray()
            for (i in 0 until queue.length()) {
                val item = queue.optJSONObject(i) ?: continue
                if (item.optString("actionId") !in done) next.put(item)
            }
            prefs(ctx).edit().putString("queue", next.toString()).apply()
        } catch (e: Exception) {}
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val alarmId = intent.getStringExtra("alarmId")
        if (!alarmId.isNullOrEmpty()) LifeNotifications.showByAlarmId(ctx, alarmId)
        else show(ctx, intent.getStringExtra("title") ?: "Jibino", intent.getStringExtra("body") ?: "")
    }
    companion object {
        fun show(ctx: Context, title: String, body: String) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(
                NotificationChannel("jibino_remind", "یادآوری‌های Jibino", NotificationManager.IMPORTANCE_HIGH))
            val open = PendingIntent.getActivity(ctx, 9,
                Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val n = NotificationCompat.Builder(ctx, "jibino_remind")
                .setSmallIcon(R.mipmap.ic_launcher).setContentTitle(title).setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setContentIntent(open).setAutoCancel(true).setPriority(NotificationCompat.PRIORITY_HIGH).build()
            try { nm.notify((System.currentTimeMillis() % 100000).toInt(), n) } catch (e: SecurityException) {}
        }
    }
}


class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) LifeNotifications.rescheduleAll(ctx)
    }
}
