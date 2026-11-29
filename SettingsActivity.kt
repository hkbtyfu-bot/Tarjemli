package com.tarjemli.app

import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputEditText
import com.tarjemli.app.translate.Providers
import com.tarjemli.app.translate.TranslationException
import com.tarjemli.app.translate.TranslationRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsActivity : AppCompatActivity() {

    private val providerCodes = listOf("mlkit", "gemini", "openai")

    private lateinit var settings: SettingsStore
    private lateinit var spProvider: Spinner
    private lateinit var tvProviderNote: TextView
    private lateinit var groupGemini: View
    private lateinit var groupOpenAi: View
    private lateinit var etGeminiKey: TextInputEditText
    private lateinit var etGeminiModel: TextInputEditText
    private lateinit var etOpenAiBase: TextInputEditText
    private lateinit var etOpenAiKey: TextInputEditText
    private lateinit var etOpenAiModel: TextInputEditText
    private lateinit var spScan: Spinner
    private lateinit var spOcr: Spinner
    private lateinit var spBg: Spinner
    private lateinit var seekAlpha: SeekBar
    private lateinit var seekFont: SeekBar
    private lateinit var tvAlpha: TextView
    private lateinit var tvFont: TextView
    private lateinit var swClear: MaterialSwitch
    private lateinit var etGlossary: TextInputEditText
    private lateinit var etHint: TextInputEditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        settings = SettingsStore(this)

        spProvider = findViewById(R.id.spProvider)
        tvProviderNote = findViewById(R.id.tvProviderNote)
        groupGemini = findViewById(R.id.groupGemini)
        groupOpenAi = findViewById(R.id.groupOpenAi)
        etGeminiKey = findViewById(R.id.etGeminiKey)
        etGeminiModel = findViewById(R.id.etGeminiModel)
        etOpenAiBase = findViewById(R.id.etOpenAiBase)
        etOpenAiKey = findViewById(R.id.etOpenAiKey)
        etOpenAiModel = findViewById(R.id.etOpenAiModel)
        spScan = findViewById(R.id.spScan)
        spOcr = findViewById(R.id.spOcr)
        spBg = findViewById(R.id.spBg)
        seekAlpha = findViewById(R.id.seekAlpha)
        seekFont = findViewById(R.id.seekFont)
        tvAlpha = findViewById(R.id.tvAlpha)
        tvFont = findViewById(R.id.tvFont)
        swClear = findViewById(R.id.swClear)
        etGlossary = findViewById(R.id.etGlossary)
        etHint = findViewById(R.id.etHint)

        fun fill(sp: Spinner, arrayRes: Int) {
            sp.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, resources.getStringArray(arrayRes))
        }
        fill(spProvider, R.array.providers)
        fill(spScan, R.array.scan_speeds)
        fill(spOcr, R.array.ocr_qualities)
        fill(spBg, R.array.bg_colors)

        spProvider.setSelection(providerCodes.indexOf(settings.provider).coerceAtLeast(0))
        spScan.setSelection(settings.scanSpeed)
        spOcr.setSelection(settings.ocrQuality)
        spBg.setSelection(settings.overlayBg)
        etGeminiKey.setText(settings.geminiKey)
        etGeminiModel.setText(settings.geminiModel)
        etOpenAiBase.setText(settings.openAiBase)
        etOpenAiKey.setText(settings.openAiKey)
        etOpenAiModel.setText(settings.openAiModel)
        swClear.isChecked = settings.clearOnEmpty
        etGlossary.setText(settings.glossary)
        etHint.setText(settings.gameHint)

        seekAlpha.progress = settings.overlayAlpha - 20
        seekFont.progress = settings.overlayTextSp - 12
        updateLabels()
        val labelListener = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) = updateLabels()
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        }
        seekAlpha.setOnSeekBarChangeListener(labelListener)
        seekFont.setOnSeekBarChangeListener(labelListener)

        spProvider.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) = updateProviderUi()
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        updateProviderUi()

        findViewById<View>(R.id.btnTest).setOnClickListener { testProvider(it) }
        findViewById<View>(R.id.btnClearCache).setOnClickListener {
            lifecycleScope.launch {
                withContext(Dispatchers.IO) { Db.get(this@SettingsActivity).clearCache() }
                Toast.makeText(this@SettingsActivity, "تم مسح ذاكرة الترجمة المؤقتة", Toast.LENGTH_SHORT).show()
            }
        }
        findViewById<View>(R.id.btnSave).setOnClickListener {
            save()
            Toast.makeText(this, "تم الحفظ", Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    override fun onPause() {
        save() // settings apply immediately, no need to press "save"
        super.onPause()
    }

    private fun updateLabels() {
        tvAlpha.text = "${getString(R.string.label_alpha)}: ${seekAlpha.progress + 20}%"
        tvFont.text = "${getString(R.string.label_font)}: ${seekFont.progress + 12}"
    }

    private fun updateProviderUi() {
        val code = providerCodes[spProvider.selectedItemPosition.coerceIn(0, providerCodes.size - 1)]
        groupGemini.visibility = if (code == "gemini") View.VISIBLE else View.GONE
        groupOpenAi.visibility = if (code == "openai") View.VISIBLE else View.GONE
        tvProviderNote.text = when (code) {
            "gemini" -> "أفضل جودة وفهم للسياق. يحتاج اتصالاً بالإنترنت ومفتاح Gemini API (يمكنك إنشاء مفتاح من Google AI Studio). يُرسَل النص المقروء فقط وليس الصور. الترجمة غير لحظية: تستغرق عادةً من نصف ثانية إلى عدة ثوانٍ."
            "openai" -> "يعمل مع أي خدمة تدعم واجهة OpenAI Chat Completions (OpenAI، OpenRouter، Groq، خادم محلي…). يحتاج إنترنتاً ومفتاح API. يُرسَل النص المقروء فقط."
            else -> "مجاني وبلا مفتاح. بعد تنزيل نموذج اللغة مرة واحدة (يحتاج إنترنت أول مرة) يعمل دون اتصال. الجودة أقل من Gemini/OpenAI ولا يستخدم السياق ولا قاموس المصطلحات."
        }
    }

    private fun save() {
        settings.provider = providerCodes[spProvider.selectedItemPosition.coerceIn(0, providerCodes.size - 1)]
        settings.geminiKey = etGeminiKey.text?.toString().orEmpty()
        settings.geminiModel = etGeminiModel.text?.toString().orEmpty().ifBlank { "gemini-3.8-flash" }
        settings.openAiBase = etOpenAiBase.text?.toString().orEmpty().ifBlank { "https://api.openai.com/v1" }
        settings.openAiKey = etOpenAiKey.text?.toString().orEmpty()
        settings.openAiModel = etOpenAiModel.text?.toString().orEmpty().ifBlank { "gpt-4o-mini" }
        settings.scanSpeed = spScan.selectedItemPosition.coerceAtLeast(0)
        settings.ocrQuality = spOcr.selectedItemPosition.coerceAtLeast(0)
        settings.overlayBg = spBg.selectedItemPosition.coerceAtLeast(0)
        settings.overlayAlpha = seekAlpha.progress + 20
        settings.overlayTextSp = seekFont.progress + 12
        settings.clearOnEmpty = swClear.isChecked
        settings.glossary = etGlossary.text?.toString().orEmpty()
        settings.gameHint = etHint.text?.toString().orEmpty()
        if (AppState.state.value.running) TranslatorService.send(this, TranslatorService.ACTION_RELOAD)
    }

    private fun testProvider(button: View) {
        save()
        val problem = settings.providerProblem()
        if (problem != null) {
            AlertDialog.Builder(this).setMessage(problem).setPositiveButton("حسناً", null).show()
            return
        }
        button.isEnabled = false
        val provider = Providers.create(settings)
        lifecycleScope.launch {
            val message = try {
                val out = provider.translate(
                    TranslationRequest(
                        text = "Hello! Are you ready for the adventure?",
                        sourceLang = "en",
                        targetLang = settings.targetLang,
                        glossary = settings.glossary,
                        hint = settings.gameHint
                    )
                )
                "✓ يعمل بنجاح.\n\nنتيجة التجربة:\n$out"
            } catch (e: CancellationException) {
                throw e
            } catch (e: TranslationException) {
                "✗ ${e.message}"
            } catch (e: Exception) {
                "✗ حدث خطأ غير متوقع"
            } finally {
                provider.close()
                button.isEnabled = true
            }
            AlertDialog.Builder(this@SettingsActivity).setMessage(message).setPositiveButton("حسناً", null).show()
        }
    }
}
