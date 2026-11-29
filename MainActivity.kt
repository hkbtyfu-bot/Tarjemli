package com.tarjemli.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var settings: SettingsStore
    private lateinit var tvStatus: TextView
    private lateinit var tvProviderInfo: TextView
    private lateinit var btnToggle: MaterialButton
    private lateinit var btnRegion: MaterialButton
    private lateinit var btnPause: MaterialButton
    private lateinit var spSource: Spinner
    private lateinit var spTarget: Spinner

    private var pendingSelect = false
    private var askedNotifications = false

    private val captureLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
            val data = res.data
            if (res.resultCode == Activity.RESULT_OK && data != null) {
                TranslatorService.start(this, res.resultCode, data, pendingSelect)
                moveTaskToBack(true) // let the user get to the game / app they want to translate
            } else {
                Toast.makeText(this, "لم تتم الموافقة على التقاط الشاشة", Toast.LENGTH_LONG).show()
            }
            pendingSelect = false
        }

    private val notificationLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            askedNotifications = true
            beginStart(pendingSelect) // notifications are optional: continue either way
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        settings = SettingsStore(this)

        tvStatus = findViewById(R.id.tvStatus)
        tvProviderInfo = findViewById(R.id.tvProviderInfo)
        btnToggle = findViewById(R.id.btnToggle)
        btnRegion = findViewById(R.id.btnRegion)
        btnPause = findViewById(R.id.btnPause)
        spSource = findViewById(R.id.spSource)
        spTarget = findViewById(R.id.spTarget)

        setupLanguageSpinners()

        btnToggle.setOnClickListener {
            if (AppState.state.value.running) {
                TranslatorService.send(this, TranslatorService.ACTION_STOP)
            } else {
                beginStart(false)
            }
        }
        btnRegion.setOnClickListener {
            if (AppState.state.value.running) {
                TranslatorService.send(this, TranslatorService.ACTION_SELECT_REGION)
                moveTaskToBack(true)
            } else {
                beginStart(true)
            }
        }
        btnPause.setOnClickListener {
            TranslatorService.send(this, TranslatorService.ACTION_TOGGLE_PAUSE)
        }
        findViewById<View>(R.id.btnSettings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        findViewById<View>(R.id.btnHistory).setOnClickListener {
            startActivity(Intent(this, HistoryActivity::class.java))
        }
        findViewById<View>(R.id.btnAbout).setOnClickListener {
            startActivity(Intent(this, AboutActivity::class.java))
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                AppState.state.collect { render(it) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        renderProviderInfo()
    }

    private fun setupLanguageSpinners() {
        spSource.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, Languages.sources.map { it.nameAr })
        spTarget.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, Languages.targets.map { it.nameAr })
        spSource.setSelection(Languages.sources.indexOfFirst { it.code == settings.sourceLang }.coerceAtLeast(0))
        spTarget.setSelection(Languages.targets.indexOfFirst { it.code == settings.targetLang }.coerceAtLeast(0))

        spSource.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val code = Languages.sources[position].code
                if (code != settings.sourceLang) {
                    settings.sourceLang = code
                    notifyServiceIfRunning()
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        spTarget.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val code = Languages.targets[position].code
                if (code != settings.targetLang) {
                    settings.targetLang = code
                    notifyServiceIfRunning()
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }

    private fun notifyServiceIfRunning() {
        if (AppState.state.value.running) TranslatorService.send(this, TranslatorService.ACTION_RELOAD)
    }

    private fun render(s: UiState) {
        btnToggle.setText(if (s.running) R.string.btn_stop else R.string.btn_start)
        btnPause.isEnabled = s.running && s.hasRegion
        btnPause.setText(if (s.paused) R.string.btn_resume else R.string.btn_pause)
        tvStatus.text = when {
            !s.running && s.status.isNotEmpty() -> s.status
            !s.running -> "متوقفة. اضغط «بدء الترجمة» ثم وافق على التقاط الشاشة."
            s.paused -> "تعمل — متوقفة مؤقتاً."
            !s.hasRegion -> "تعمل — لم تُحدَّد منطقة الترجمة بعد."
            else -> "تعمل — تتم مراقبة المنطقة المحددة فقط."
        }
    }

    private fun renderProviderInfo() {
        val problem = settings.providerProblem()
        tvProviderInfo.text = when {
            problem != null -> "⚠ $problem"
            settings.provider == "mlkit" ->
                "المحرك: على الجهاز — مجاني ويعمل دون إنترنت بعد تنزيل النموذج مرة واحدة، لكن جودته أقل. لأفضل جودة اختر Gemini من الإعدادات."
            else ->
                "المحرك: عبر الإنترنت — يُرسَل النص المقروء فقط (وليس صور الشاشة) إلى المزوّد، والترجمة ليست لحظية بل تستغرق ثانية أو أكثر."
        }
    }

    // ------------------------------------------------------------------ start flow

    private fun beginStart(selectRegion: Boolean) {
        pendingSelect = selectRegion

        val problem = settings.providerProblem()
        if (problem != null) {
            AlertDialog.Builder(this)
                .setMessage(problem)
                .setPositiveButton(R.string.btn_settings) { _, _ -> startActivity(Intent(this, SettingsActivity::class.java)) }
                .setNegativeButton(R.string.ov_cancel, null)
                .show()
            return
        }

        if (!Settings.canDrawOverlays(this)) {
            AlertDialog.Builder(this)
                .setMessage("لعرض الترجمة فوق الألعاب والتطبيقات يحتاج ترجملي إلى صلاحية «العرض فوق التطبيقات الأخرى». سيتم فتح الإعدادات الآن، فعِّل الصلاحية ثم ارجع واضغط «بدء الترجمة» مرة أخرى.")
                .setPositiveButton("فتح الإعدادات") { _, _ ->
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                }
                .setNegativeButton(R.string.ov_cancel, null)
                .show()
            return
        }

        if (Build.VERSION.SDK_INT >= 33 && !askedNotifications &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }

        val mpm = getSystemService(MediaProjectionManager::class.java)
        val intent = if (Build.VERSION.SDK_INT >= 34) {
            // Ask for the whole screen: capturing a single app would not include games/apps opened later.
            mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            mpm.createScreenCaptureIntent()
        }
        captureLauncher.launch(intent)
    }
}
