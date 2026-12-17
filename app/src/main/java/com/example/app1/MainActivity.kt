package com.example.app1

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

class MainActivity : AppCompatActivity(), SensorEventListener {

    companion object {
        private const val MIN_LUX = 100f                 // Condition 1 threshold
        private const val MAX_BRIGHTNESS = 255           // Condition 2 target
        private const val REQUIRED_STEPS = 10            // Condition 3 threshold
        private const val ROLLOVER_GRACE_SECONDS = 5     // Condition 5 tolerance
        // Locale.US so the digits are always ASCII 0-9, whatever the device language.
        private val TIME_FORMAT: DateTimeFormatter =
            DateTimeFormatter.ofPattern("HH:mm", Locale.US)
    }

    private lateinit var etPassword: EditText
    private lateinit var tvStatus: TextView
    private lateinit var tvLive: TextView

    private lateinit var sensorManager: SensorManager
    private lateinit var audioManager: AudioManager
    private var lightSensor: Sensor? = null
    private var stepSensor: Sensor? = null

    // Latest light reading. Null until the first event after registration.
    private var currentLux: Float? = null

    // Step counter state. startSteps is the baseline taken from the first
    // event after (re)registration in onResume.
    private var startSteps: Float? = null
    private var stepsSinceStart = 0
    private var stepListenerRegistered = false

    // ---------- Runtime permission: ACTIVITY_RECOGNITION ----------
    private val stepPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            // GRANTED: onResume runs right after the dialog closes and registers
            // the step sensor. Calling it here as well is harmless (it's idempotent).
            tvStatus.text = "Permission granted. Start walking: 10 steps are required."
            registerStepSensor()
        } else {
            // DENIED: the step condition can never pass. If the system won't show
            // the dialog again ("Don't ask again" / denied twice), point the user to Settings.
            val canAskAgain = shouldShowRequestPermissionRationale(
                Manifest.permission.ACTIVITY_RECOGNITION
            )
            tvStatus.text = if (canAskAgain) {
                "Physical-activity permission denied. The step condition will fail. " +
                    "Press Login to be asked again."
            } else {
                "Physical-activity permission permanently denied. Enable it in " +
                    "Settings > Apps > ${getString(R.string.app_name)} > Permissions."
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        etPassword = findViewById(R.id.etPassword)
        tvStatus = findViewById(R.id.tvStatus)
        tvLive = findViewById(R.id.tvLive)
        findViewById<Button>(R.id.btnLogin).setOnClickListener { attemptLogin() }

        sensorManager = getSystemService(SENSOR_SERVICE) as SensorManager
        audioManager = getSystemService(AUDIO_SERVICE) as AudioManager
        lightSensor = sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT)
        stepSensor = sensorManager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)

        // Ask once here, NOT in onResume. The permission dialog pauses and resumes
        // the activity, so asking in onResume after a denial would loop forever.
        if (savedInstanceState == null && !hasStepPermission()) {
            requestStepPermission()
        }
    }

    // ---------- Sensor lifecycle: register in onResume, unregister in onPause ----------
    override fun onResume() {
        super.onResume()
        lightSensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
        }
        // Reset the step baseline every time the screen is (re)entered. The next
        // step event becomes the new startSteps.
        startSteps = null
        stepsSinceStart = 0
        if (hasStepPermission()) registerStepSensor()
        updateLiveReadings()
    }

    override fun onPause() {
        super.onPause()
        // Unregister everything to avoid battery drain and leaking the listener.
        sensorManager.unregisterListener(this)
        stepListenerRegistered = false
        currentLux = null // don't trust a stale reading after we come back
    }

    private fun registerStepSensor() {
        val sensor = stepSensor ?: return
        if (stepListenerRegistered) return
        stepListenerRegistered = sensorManager.registerListener(
            this, sensor, SensorManager.SENSOR_DELAY_UI
        )
    }

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            // CONDITION 1: TYPE_LIGHT reports ambient illuminance in lux in values[0].
            Sensor.TYPE_LIGHT -> currentLux = event.values[0]

            // CONDITION 3: TYPE_STEP_COUNTER reports the TOTAL steps since the last
            // reboot. The first value we get is the baseline; after that we count
            // the difference (current - baseline).
            Sensor.TYPE_STEP_COUNTER -> {
                val total = event.values[0]
                val baseline = startSteps ?: total.also { startSteps = it }
                stepsSinceStart = (total - baseline).toInt()
            }
        }
        updateLiveReadings()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    // ---------- Login check ----------
    private fun attemptLogin() {
        // Capture the time FIRST so it's as close to the button press as possible.
        val now = LocalTime.now()
        val input = etPassword.text.toString().trim()
        val failures = mutableListOf<String>()

        // CONDITION 1: ambient light >= 100 lux.
        val lux = currentLux
        when {
            lightSensor == null -> failures += "Light: this device has no ambient light sensor"
            lux == null -> failures += "Light: no reading received yet"
            lux < MIN_LUX -> failures += "Light: %.0f lux (need >= %.0f)".format(lux, MIN_LUX)
        }

        // CONDITION 2: screen brightness must be exactly the maximum (255). We read the
        // current value, so it doesn't matter whether it was set manually or by adaptive brightness.
        val brightness = readScreenBrightness()
        if (brightness != MAX_BRIGHTNESS) {
            failures += "Brightness: $brightness/255 (must be max)"
        }

        // CONDITION 3: at least 10 steps since this screen was entered.
        when {
            stepSensor == null -> failures += "Steps: this device has no step counter sensor"
            !hasStepPermission() -> {
                failures += "Steps: physical-activity permission not granted"
                requestStepPermission() // ask again; ignored by the system if permanently denied
            }
            stepsSinceStart < REQUIRED_STEPS ->
                failures += "Steps: $stepsSinceStart/$REQUIRED_STEPS"
        }

        // CONDITION 4: ringer mode must be NORMAL (not SILENT or VIBRATE).
        val ringer = audioManager.ringerMode
        if (ringer != AudioManager.RINGER_MODE_NORMAL) {
            failures += "Ringer: ${ringerModeName(ringer)} (must be NORMAL)"
        }

        // CONDITION 5: password equals current time "HH:mm" (with the rollover grace rule).
        if (!isTimePasswordValid(input, now)) {
            failures += "Password: incorrect"
        }

        if (failures.isEmpty()) {
            tvStatus.text = "Login successful!"
            startActivity(Intent(this, SuccessActivity::class.java))
        } else {
            tvStatus.text = "Login failed:\n• " + failures.joinToString("\n• ")
        }
    }

    /**
     * CONDITION 5: the password must equal the current time as "HH:mm" (24h).
     * The previous minute is also accepted, but ONLY during the first 5 seconds of
     * the current minute (the user typed it just before the minute changed).
     * After those 5 seconds a previous-minute value is stale and rejected.
     * Nothing older than one minute is ever accepted.
     * LocalTime.minusMinutes wraps around midnight correctly (00:00 -> 23:59).
     */
    private fun isTimePasswordValid(input: String, now: LocalTime): Boolean {
        if (input == now.format(TIME_FORMAT)) return true
        val inGraceWindow = now.second < ROLLOVER_GRACE_SECONDS
        return inGraceWindow && input == now.minusMinutes(1).format(TIME_FORMAT)
    }

    /** CONDITION 2: Settings.System.SCREEN_BRIGHTNESS (0-255). Reading it needs no permission. */
    private fun readScreenBrightness(): Int =
        Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, -1)

    private fun hasStepPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(
                this, Manifest.permission.ACTIVITY_RECOGNITION
            ) == PackageManager.PERMISSION_GRANTED

    private fun requestStepPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            stepPermissionLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION)
        }
    }

    private fun ringerModeName(mode: Int) = when (mode) {
        AudioManager.RINGER_MODE_NORMAL -> "NORMAL"
        AudioManager.RINGER_MODE_VIBRATE -> "VIBRATE"
        AudioManager.RINGER_MODE_SILENT -> "SILENT"
        else -> "UNKNOWN($mode)"
    }

    /** Debug panel showing the live readings. Refreshed on every sensor event. */
    private fun updateLiveReadings() {
        val luxText = currentLux?.let { "%.0f".format(it) } ?: "—"
        tvLive.text = buildString {
            appendLine("Light:      $luxText lux")
            appendLine("Brightness: ${readScreenBrightness()}/255")
            appendLine("Steps:      $stepsSinceStart/$REQUIRED_STEPS")
            append("Ringer:     ${ringerModeName(audioManager.ringerMode)}")
        }
    }
}
