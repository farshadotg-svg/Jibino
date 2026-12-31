package ir.farshad.jibino
import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.os.*
import android.provider.Telephony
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
            override fun onPageFinished(v: WebView?, url: String?) { drainQueue() }
        }
        web.addJavascriptInterface(Bridge(), "JibinoNative")
        setContentView(web)
        if (s == null) web.loadUrl("file:///android_asset/index.html")
        requestPerms()
    }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); drainQueue() }
    override fun onResume() { super.onResume(); if (::web.isInitialized) drainQueue() }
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
            val js = "window.__jibinoSms && window.__jibinoSms(${JSONObject.quote(o.optString("body"))},${JSONObject.quote(o.optString("sender"))});"
            web.post { web.evaluateJavascript(js, null) }
        }
    }
    inner class Bridge {
        @JavascriptInterface fun requestPermissions() { runOnUiThread { requestPerms() } }
        @JavascriptInterface fun permissionStatus(): String {
            val sms = ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED
            val notif = Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            return "sms=" + (if (sms) 1 else 0) + ",notif=" + (if (notif) 1 else 0)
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
    fun enqueue(ctx: Context, sender: String, body: String) {
        val prefs = ctx.getSharedPreferences("jibino_queue", Context.MODE_PRIVATE)
        val hash = MessageDigest.getInstance("SHA-256").digest("$sender|$body".toByteArray())
            .joinToString("") { "%02x".format(it) }
        val seen = prefs.getStringSet("seen", mutableSetOf())!!.toMutableSet()
        if (hash in seen) return
        seen.add(hash); if (seen.size > 500) seen.remove(seen.first())
        val arr = JSONArray(prefs.getString("pending", "[]"))
        arr.put(JSONObject().put("sender", sender).put("body", body).put("hash", hash))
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
            SmsQueue.enqueue(ctx, sender, body)
            notify(ctx, body)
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
    private fun notify(ctx: Context, body: String) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(
            NotificationChannel("jibino_tx", "تراکنش‌های Jibino", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(ctx, 1,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        fun act(code: Int, label: String): NotificationCompat.Action {
            val pi = PendingIntent.getBroadcast(ctx, code,
                Intent(ctx, NotifActionReceiver::class.java).putExtra("action", label),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            return NotificationCompat.Action(0, label, pi)
        }
        val amount = Regex("[0-9۰-۹][0-9۰-۹,٬]{2,}").find(body)?.value ?: ""
        val n = NotificationCompat.Builder(ctx, "jibino_tx")
            .setSmallIcon(R.mipmap.ic_launcher).setContentTitle("Jibino")
            .setContentText(if (amount.isNotEmpty()) "تراکنش جدید: $amount — این برای چی بود؟" else "تراکنش جدید — این برای چی بود؟")
            .setStyle(NotificationCompat.BigTextStyle().bigText(body.take(300)))
            .setContentIntent(open).setAutoCancel(true).setPriority(NotificationCompat.PRIORITY_HIGH)
            .addAction(act(2, "همینه")).addAction(act(3, "نه، مال چیه؟")).addAction(act(4, "رد کن")).build()
        try { nm.notify((System.currentTimeMillis() % 100000).toInt(), n) } catch (e: SecurityException) {}
    }
}

class NotifActionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val action = intent.getStringExtra("action") ?: return
        val prefs = ctx.getSharedPreferences("jibino_queue", Context.MODE_PRIVATE)
        prefs.edit().putString("notif_action", action).apply()
        ctx.startActivity(Intent(ctx, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }
}
