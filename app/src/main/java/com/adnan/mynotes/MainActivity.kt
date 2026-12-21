package com.adnan.mynotes

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.biometrics.BiometricPrompt
import android.media.MediaRecorder
import android.net.Uri
import android.os.*
import android.print.PrintAttributes
import android.print.PrintManager
import android.webkit.*
import android.widget.Toast
import java.io.File

class MainActivity : Activity() {
    private lateinit var web: WebView
    private var fileCb: ValueCallback<Array<Uri>>? = null
    private var recorder: MediaRecorder? = null
    private var audioFile: File? = null
    private val REQ_FILE = 201
    private val REQ_AUDIO = 202
    private val REQ_SAVE = 203
    private var pendingContent = ""

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = WebView(this)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            allowFileAccess = true
            mediaPlaybackRequiresUserGesture = false
        }
        web.addJavascriptInterface(Bridge(), "AndroidBridge")
        web.webViewClient = WebViewClient()
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                wv: WebView?, cb: ValueCallback<Array<Uri>>?, params: FileChooserParams?
            ): Boolean {
                fileCb?.onReceiveValue(null)
                fileCb = cb
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                    putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*", "audio/*"))
                }
                return try {
                    @Suppress("DEPRECATION") startActivityForResult(intent, REQ_FILE); true
                } catch (_: Exception) {
                    fileCb = null; false
                }
            }
        }
        setContentView(web)
        web.loadUrl("file:///android_asset/index.html")
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        web.evaluateJavascript("window.handleBack ? window.handleBack() : false") { res ->
            if (res != "true") @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_FILE) {
            val uri = if (resultCode == RESULT_OK) data?.data else null
            fileCb?.onReceiveValue(if (uri != null) arrayOf(uri) else null)
            fileCb = null
        } else if (requestCode == REQ_SAVE && resultCode == RESULT_OK) {
            data?.data?.let { uri ->
                try {
                    contentResolver.openOutputStream(uri)?.use { it.write(pendingContent.toByteArray()) }
                    toast("ব্যাকআপ ফাইল সেভ হয়েছে ✓")
                } catch (e: Exception) { toast("সেভ করা যায়নি: ${e.message}") }
            }
        }
    }

    override fun onRequestPermissionsResult(req: Int, perms: Array<out String>, res: IntArray) {
        if (req == REQ_AUDIO && res.isNotEmpty() && res[0] == PackageManager.PERMISSION_GRANTED) startRecInternal()
    }

    private fun startRecInternal() {
        try {
            val dir = File(filesDir, "voice").apply { mkdirs() }
            audioFile = File(dir, "voice_${System.currentTimeMillis()}.m4a")
            recorder = (if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()).apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setOutputFile(audioFile!!.absolutePath)
                prepare(); start()
            }
            web.post { web.evaluateJavascript("window.onVoiceState && window.onVoiceState('recording')", null) }
            toast("ভয়েস রেকর্ডিং চালু...")
        } catch (e: Exception) { toast("রেকর্ডিং শুরু হয়নি: ${e.message}") }
    }

    private fun toast(m: String) = runOnUiThread { Toast.makeText(this, m, Toast.LENGTH_SHORT).show() }

    inner class Bridge {
        @JavascriptInterface fun showToast(msg: String) = toast(msg)

        @JavascriptInterface fun exportPdf(title: String) = runOnUiThread {
            val pm = getSystemService(Context.PRINT_SERVICE) as PrintManager
            pm.print(title.ifEmpty { "MyNote" }, web.createPrintDocumentAdapter(title), PrintAttributes.Builder().build())
        }

        @JavascriptInterface fun saveBackupFile(filename: String, content: String) = runOnUiThread {
            pendingContent = content
            val i = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = if (filename.endsWith(".json")) "application/json" else "text/plain"
                putExtra(Intent.EXTRA_TITLE, filename)
            }
            @Suppress("DEPRECATION") startActivityForResult(i, REQ_SAVE)
        }

        @JavascriptInterface fun startVoice() = runOnUiThread {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_AUDIO)
            } else startRecInternal()
        }

        @JavascriptInterface fun stopVoice() = runOnUiThread {
            try {
                recorder?.stop(); recorder?.release(); recorder = null
                val name = audioFile?.name ?: "voice.m4a"
                web.evaluateJavascript("window.onVoiceSaved && window.onVoiceSaved('$name')", null)
                toast("ভয়েস নোট সেভ হয়েছে: $name")
            } catch (_: Exception) { recorder = null }
        }

        @JavascriptInterface fun authFingerprint() = runOnUiThread {
            if (Build.VERSION.SDK_INT >= 28) {
                val bp = BiometricPrompt.Builder(this@MainActivity)
                    .setTitle("My Notes Unlock")
                    .setSubtitle("Fingerprint দিয়ে আনলক করো")
                    .setNegativeButton("PIN", mainExecutor) { _, _ -> }
                    .build()
                bp.authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult?) {
                        web.evaluateJavascript("window.onBiometricOk && window.onBiometricOk()", null)
                    }
                    override fun onAuthenticationFailed() { toast("Fingerprint মেলেনি") }
                })
            } else toast("এই ফোনে Android 9+ Fingerprint সাপোর্ট নেই")
        }
    }
}
