package com.sahaayamgo.app

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.WindowManager
import android.webkit.*
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.PhoneAuthOptions
import com.google.firebase.auth.PhoneAuthProvider
import java.util.concurrent.TimeUnit
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private var mediaPlayer: MediaPlayer? = null
    private var isVibrating: Boolean = false
    private val firebaseAuth: FirebaseAuth by lazy {
        FirebaseAuth.getInstance()
    }
    private var workerVerificationId: String? = null
    private var workerResendToken: PhoneAuthProvider.ForceResendingToken? = null
    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ -> }

    private val vibrator: Vibrator by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
            vm.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Screen lock ആയിരിക്കുമ്പോഴും ആപ്പ് കാണാൻ
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            )
        }

        createAlertChannel()
        requestNeededPermissions()

        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.setGeolocationEnabled(true)
            settings.mediaPlaybackRequiresUserGesture = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW

            webViewClient = WebViewClient()
            webChromeClient = object : WebChromeClient() {
                override fun onGeolocationPermissionsShowPrompt(
                    origin: String?,
                    callback: GeolocationPermissions.Callback?
                ) {
                    callback?.invoke(origin, true, false)
                }

                override fun onPermissionRequest(request: PermissionRequest?) {
                    request?.grant(request.resources)
                }
            }

            addJavascriptInterface(WebAppBridge(this@MainActivity), "AndroidBridge")
            addJavascriptInterface(WebAppVibrator(this@MainActivity), "AndroidVibrator")

            loadUrl("file:///android_asset/index.html")
        }

        setContentView(webView)
    }
    private fun sendWorkerOtp(phoneNumber: String) {
    android.util.Log.d("SAHAAYAMGO_OTP", "sendWorkerOtp called: $phoneNumber")
    val options = PhoneAuthOptions.newBuilder(firebaseAuth)
        .setPhoneNumber(phoneNumber)
        .setTimeout(60L, TimeUnit.SECONDS)
        .setActivity(this)
        .setCallbacks(object : PhoneAuthProvider.OnVerificationStateChangedCallbacks() {

            override fun onVerificationCompleted(credential: com.google.firebase.auth.PhoneAuthCredential) {
                signInWorkerWithCredential(credential)
            }

            override fun onVerificationFailed(e: Exception) {
                android.util.Log.e("SAHAAYAMGO_OTP", "OTP ERROR", e)
                runOnUiThread {
                    webView.evaluateJavascript(
                        "window.onNativeWorkerOtpSent(false, ${org.json.JSONObject.quote(e.message ?: "OTP failed")})",
                        null
                    )
                }
            }

            override fun onCodeSent(
                verificationId: String,
                token: PhoneAuthProvider.ForceResendingToken
            ) {
                workerVerificationId = verificationId
                workerResendToken = token

                runOnUiThread {
                    webView.evaluateJavascript(
                        "window.onNativeWorkerOtpSent(true, '')",
                        null
                    )
                }
            }
        })
        .build()

    PhoneAuthProvider.verifyPhoneNumber(options)
}
    private fun verifyWorkerOtp(code: String) {
    val verificationId = workerVerificationId ?: return

    val credential = PhoneAuthProvider.getCredential(
        verificationId,
        code
    )

    signInWorkerWithCredential(credential)
}

private fun signInWorkerWithCredential(
    credential: com.google.firebase.auth.PhoneAuthCredential
) {
    firebaseAuth.signInWithCredential(credential)
        .addOnCompleteListener(this) { task ->
            if (task.isSuccessful) {
                val user = firebaseAuth.currentUser

                runOnUiThread {
                    webView.evaluateJavascript(
                        "window.onNativeWorkerOtpVerified(true, " +
                            "${org.json.JSONObject.quote(user?.uid ?: "")}, " +
                            "${org.json.JSONObject.quote(user?.phoneNumber ?: "")})",
                        null
                    )
                }
            } else {
                runOnUiThread {
                    webView.evaluateJavascript(
                        "window.onNativeWorkerOtpVerified(false, '', '')",
                        null
                    )
                }
            }
        }
}
    private fun requestNeededPermissions() {
        val needed = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (needed.isNotEmpty()) {
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    private fun createAlertChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)

            val audioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()

            val channel = NotificationChannel(
                "sahaayamgo_alerts",
                "SahaayamGo Work Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Incoming work requests and customer alerts"
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 600, 250, 600, 250, 800)
                setSound(soundUri, audioAttributes)
                lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
            }

            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    private fun stopSirenAndVibrationInternal() {
        if (isVibrating) {
            vibrator.cancel()
            isVibrating = false
        }
        try {
            mediaPlayer?.let {
                if (it.isPlaying) it.stop()
                it.release()
            }
            mediaPlayer = null
        } catch (_: Exception) { }
    }

    inner class WebAppBridge(private val context: Context) {
       @JavascriptInterface
fun testBridge(): String {
    return "BRIDGE_OK"
}       
        @JavascriptInterface
fun sendWorkerOtp(phoneNumber: String) {
    runOnUiThread {
        android.widget.Toast.makeText(
            this@MainActivity,
            "ANDROID BRIDGE CONNECTED",
            android.widget.Toast.LENGTH_LONG
        ).show()

        this@MainActivity.sendWorkerOtp(phoneNumber)
    }
}

@JavascriptInterface
fun verifyWorkerOtp(code: String) {
    runOnUiThread {
        this@MainActivity.verifyWorkerOtp(code)
    }
}

        @JavascriptInterface
        fun showNotification(title: String?, message: String?) {
            showAlert(title, message)
        }

        @JavascriptInterface
        fun showAlert(title: String?, message: String?) {
            val safeTitle = title?.ifBlank { "SahaayamGo Alert" } ?: "SahaayamGo Alert"
            val safeMsg = message?.ifBlank { "New update on SahaayamGo" } ?: "New update on SahaayamGo"

            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                (System.currentTimeMillis() % 100000).toInt(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)

            val builder = NotificationCompat.Builder(context, "sahaayamgo_alerts")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(safeTitle)
                .setContentText(safeMsg)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setSound(soundUri)
                .setVibrate(longArrayOf(0, 600, 250, 600, 250, 800))
                .setFullScreenIntent(pendingIntent, true)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)

            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.notify((System.currentTimeMillis() % 100000).toInt(), builder.build())
        }

        @JavascriptInterface
        fun wakeAndOpenApp(title: String?, message: String?) {
            showAlert(title, message)
            try {
                val intent = Intent(context, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                }
                context.startActivity(intent)
            } catch (_: Exception) { }
        }

        @JavascriptInterface
        fun openBatterySettings() {
            try {
                val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                        data = Uri.parse("package:${context.packageName}")
                    }
                } else {
                    Intent(Settings.ACTION_SETTINGS)
                }
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
            } catch (_: Exception) { }
        }
    }

    inner class WebAppVibrator(private val context: Context) {

        @JavascriptInterface
        fun startContinuousSiren() {
            start(10000)
            try {
                if (mediaPlayer == null) {
                    val alertUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                        ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                    mediaPlayer = MediaPlayer().apply {
                        setDataSource(context, alertUri)
                        setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_ALARM)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                .build()
                        )
                        isLooping = true
                        prepare()
                        start()
                    }
                } else if (mediaPlayer?.isPlaying == false) {
                    mediaPlayer?.start()
                }
            } catch (_: Exception) { }
        }

        @JavascriptInterface
        fun stopContinuousSiren() {
            stop()
            stopSirenAndVibrationInternal()
        }

        @JavascriptInterface
        fun start(patternMs: Long = 1000) {
            val pattern = longArrayOf(0, 600, 300, 600, 300)
            isVibrating = true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createWaveform(pattern, 0))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(pattern, 0)
            }
        }

        @JavascriptInterface
        fun stop() {
            isVibrating = false
            vibrator.cancel()
        }
    }

    override fun onDestroy() {
        stopSirenAndVibrationInternal()
        super.onDestroy()
    }
}
