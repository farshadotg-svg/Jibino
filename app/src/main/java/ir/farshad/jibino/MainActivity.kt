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
    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        web = WebView(this)
        web.settings.apply {
            javaScriptEnabled = true; domStorageEnabled = true; databaseEnabled = true
            allowFileAccess = true; allowContentAccess = true
            setSupportZoom(false); builtInZoomControls = false; displayZoomControls = false
            mediaPlaybackRequiresUserGesture = false
        }
        web.webChromeClient = WebChromeClient()
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(v: WebView?, url: String?) {
                drainQueue()
                if (intent?.getBooleanExtra("open_pending", false) == true) openPendingInWeb()
            }
        }
        web.addJavascriptInterface(Bridge(), "JibinoNative")
        setContentView(web)
        if (s == null) web.loadUrl("file:///android_asset/index.html")
        requestPerms()
    }
    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i); setIntent(i); drainQueue()
        if (i.getBooleanExtra("open_pending", false)) openPendingInWeb()
    }
    override fun onResume() { super.onResume(); if (::web.isInitialized) drainQueue() }
    private fun openPendingInWeb() {
        if (!::web.isInitialized) return
        web.postDelayed({
            web.evaluateJavascript("window.__jibinoOpenPending && window.__jibinoOpenPending();", null)
        }, 450)
    }
    private fun requestPerms() {
        val need = mutableListOf<String>()
        for (p in listOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS))
            if (ContextCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED) need.add(p)
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.POST_NOTIFICATIONS)
        if (need.isNotEmpty()) ActivityCompat.requestPermissions(this, need.toTypedArray(), 7)
    }
    private fun drainQueue() {
        val prefs = getSharedPreferences("jibino_queue", MODE_PRIVATE)
        val raw = prefs.getString("pending", "[]") ?: "[]"
        if (raw == "[]") return
        prefs.edit().putString("pending", "[]").apply()
        val arr = JSONArray(raw)
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val js = "window.__jibinoSms && window.__jibinoSms(${JSONObject.quote(o.optString("body"))},${JSONObject.quote(o.optString("sender"))},${o.optLong("receivedAt", System.currentTimeMillis())});"
            web.post { web.evaluateJavascript(js, null) }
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
        @JavascriptInterface fun updatePendingNotification(payload: String) {
            PendingNotification.syncFromWeb(this@MainActivity, payload)
        }
        @JavascriptInterface fun scheduleReminder(id: String, whenMs: Long, title: String, body: String) {
            val am = getSystemService(AlarmManager::class.java)
            val pi = PendingIntent.getBroadcast(this@MainActivity, id.hashCode(),
                Intent(this@MainActivity, ReminderReceiver::class.java).putExtra("title", title).putExtra("body", body),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            try { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, whenMs, pi) } catch (e: Exception) {}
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
    fun enqueue(ctx: Context, sender: String, body: String, receivedAt: Long = System.currentTimeMillis()) {
        val prefs = ctx.getSharedPreferences("jibino_queue", Context.MODE_PRIVATE)
        val hash = MessageDigest.getInstance("SHA-256").digest("$sender|$body".toByteArray())
            .joinToString("") { "%02x".format(it) }
        val seen = prefs.getStringSet("seen", mutableSetOf())!!.toMutableSet()
        if (hash in seen) return
        seen.add(hash); if (seen.size > 500) seen.remove(seen.first())
        val arr = JSONArray(prefs.getString("pending", "[]"))
        arr.put(JSONObject().put("sender", sender).put("body", body).put("hash", hash).put("receivedAt", receivedAt))
        prefs.edit().putString("pending", arr.toString()).putStringSet("seen", seen).apply()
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
            SmsQueue.enqueue(ctx, sender, body, receivedAt)
            PendingNotification.addFromSms(ctx, body, receivedAt)
        }
    }
    private fun looksBank(sender: String, body: String): Boolean {
        var s = sender.replace(" ", "").replace("-", "")
        if (s.startsWith("+98")) s = s.removePrefix("+98")
        else if (s.startsWith("0098")) s = s.removePrefix("0098")
        else if (s.startsWith("98") && listOf("9","1000","2000","3000","5000").any { s.substring(2).startsWith(it) }) s = s.substring(2)
        if (s.length == 10 && s.startsWith("9")) s = "0" + s
        val official = !s.startsWith("09") && (s.startsWith("3000") || s.startsWith("2000") ||
            s.startsWith("1000") || s.startsWith("5000") ||
            s.contains("blu", true) || s.contains("bank", true) ||
            listOf("pasargad","tejarat","saderat","melli","shahr","mehr").any { s.contains(it, true) })
        val money = listOf("برداشت","واریز","خرید","پرداخت","انتقال","موجودی").any { body.contains(it) }
        val otp = body.contains("رمز") || body.contains("کد تایید") || body.contains("کد تأیید")
        return official && money && !otp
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
        val income = listOf("واریز", "دریافت", "شارژ حساب").any { text.contains(it) }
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
        val m = Regex("""(?:واریز|برداشت|خرید|انتقال|پرداخت|مبلغ)[^\d]{0,24}([\d,]{4,})\s*(ریال|تومان)?""")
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
            else -> ctx.startActivity(Intent(ctx, MainActivity::class.java)
                .putExtra("open_pending", true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP))
        }
    }
}


class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        show(ctx, intent.getStringExtra("title") ?: "Jibino", intent.getStringExtra("body") ?: "")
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
