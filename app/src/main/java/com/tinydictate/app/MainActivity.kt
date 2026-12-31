package com.tinydictate.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.tinydictate.app.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var engine: TinyAsrEngine

    private val micPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) {
                Toast.makeText(this, "Microphone permission is required for dictation", Toast.LENGTH_SHORT).show()
            }
            refreshStatus()
        }

    private val notifPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            refreshStatus()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        engine = TinyAsrEngine.getInstance(this)

        setupLanguageSelector()
        setupButtons()
        extractModelsIfNeeded()
    }

    private var isTestMicActive = false

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    override fun onDestroy() {
        if (isTestMicActive) {
            isTestMicActive = false
            engine.stopListening()
        }
        super.onDestroy()
    }

    private fun setupLanguageSelector() {
        val current = DictationPrefs.getLanguage(this)
        if (current == DictationPrefs.LANG_HI) {
            binding.radioHindi.isChecked = true
        } else {
            binding.radioEnglish.isChecked = true
        }

        binding.langGroup.setOnCheckedChangeListener { _, checkedId ->
            val lang = if (checkedId == R.id.radio_hindi) {
                DictationPrefs.LANG_HI
            } else {
                DictationPrefs.LANG_EN
            }
            DictationPrefs.setLanguage(this, lang)
            binding.tvStatus.text = "Loading ${if (lang == "hi") "Hindi" else "English"} model..."
            engine.preloadModel(lang) { result ->
                binding.tvStatus.text = if (result.isSuccess) {
                    "Ready offline (${if (lang == "hi") "Hindi" else "English"})"
                } else {
                    "Model error: ${result.exceptionOrNull()?.message}"
                }
            }
        }
    }

    private fun setupButtons() {
        binding.btnGrantMic.setOnClickListener {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        binding.btnGrantOverlay.setOnClickListener {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        }

        binding.btnOpenAccessibility.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        binding.btnOpenVoiceInput.setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
            } catch (_: Throwable) {
                startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
            }
        }

        binding.btnToggleFloating.setOnClickListener {
            if (FloatingMicService.isRunning) {
                stopService(Intent(this, FloatingMicService::class.java))
                binding.root.postDelayed({ refreshStatus() }, 150)
                return@setOnClickListener
            }

            if (!hasMicPermission()) {
                Toast.makeText(this, "Grant Microphone permission first", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Allow Floating Overlay permission first", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            val serviceIntent = Intent(this, FloatingMicService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(serviceIntent)
            } else {
                startService(serviceIntent)
            }
            binding.root.postDelayed({ refreshStatus() }, 200)
        }

        binding.btnTestMic.setOnClickListener {
            if (!hasMicPermission()) {
                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                return@setOnClickListener
            }
            if (engine.isListening()) {
                engine.stopListening()
                return@setOnClickListener
            }
            val lang = DictationPrefs.getLanguage(this)
            engine.startListening(lang, object : TinyAsrEngine.Listener {
                override fun onStateChanged(recording: Boolean, lang: String) {
                    isTestMicActive = recording
                    if (!isDestroyed) {
                        binding.btnTestMic.text = if (recording) "Stop Test Mic" else "Test Offline Mic Here"
                    }
                }

                override fun onPartial(text: String) {
                    if (!isDestroyed) binding.tvLivePartial.text = text
                }

                override fun onCommit(text: String) {
                    if (isDestroyed) return
                    val existing = binding.etTestBox.text?.toString() ?: ""
                    val next = if (existing.isEmpty()) text else "$existing $text"
                    binding.etTestBox.setText(next)
                    binding.etTestBox.setSelection(next.length)
                    binding.tvLivePartial.text = ""
                }

                override fun onError(message: String) {
                    if (!isDestroyed) {
                        Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show()
                    }
                }
            })
        }
    }

    private fun extractModelsIfNeeded() {
        if (ModelManager.areModelsReady(this)) {
            binding.tvStatus.text = "Offline models ready (English + Hindi)"
            return
        }
        binding.tvStatus.text = "Extracting bundled offline models..."
        Thread {
            try {
                ModelManager.ensureModelsExtracted(this) { msg ->
                    runOnUiThread { binding.tvStatus.text = msg }
                }
            } catch (t: Throwable) {
                runOnUiThread {
                    binding.tvStatus.text = "Model setup error: ${t.message}"
                }
            }
        }.start()
    }

    private fun hasMicPermission(): Boolean {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun refreshStatus() {
        val micOk = hasMicPermission()
        val overlayOk = Settings.canDrawOverlays(this)
        val accOk = DictationAccessibilityService.isConnected()

        binding.btnGrantMic.text = if (micOk) "Microphone: Ready" else "Grant Microphone"
        binding.btnGrantOverlay.text = if (overlayOk) "Overlay: Ready" else "Allow Floating Overlay"
        binding.btnOpenAccessibility.text = if (accOk) "Auto-Type (Accessibility): Ready" else "Enable Accessibility"

        binding.btnToggleFloating.text = if (FloatingMicService.isRunning) {
            "Stop Floating Mic Bubble"
        } else {
            "Start Floating Mic Bubble"
        }
    }
}
