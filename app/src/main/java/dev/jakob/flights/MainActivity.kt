package dev.jakob.flights

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

class MainActivity : Activity(), SensorEventListener, LocationListener {

    private lateinit var texture: TextureView
    private lateinit var sky: OverlayView
    private lateinit var status: TextView
    private lateinit var rangeBtn: TextView
    private lateinit var alignBtn: TextView
    private lateinit var resetBtn: TextView
    private var camera: CameraPreview? = null

    private lateinit var sensors: SensorManager
    private lateinit var locations: LocationManager
    private val prefs by lazy { getSharedPreferences("overhead", Context.MODE_PRIVATE) }

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()

    private val ranges = intArrayOf(25, 50, 100, 200)
    private var rangeKm = 50
    private var location: Location? = null
    private var lastFetchMs = 0L
    private var provider: String? = null
    private var fetchError: String? = null
    private var compassAccuracy = SensorManager.SENSOR_STATUS_ACCURACY_HIGH
    private var resumed = false
    private var permissionDenied = false

    private val smoothed = FloatArray(9)
    private var haveRotation = false

    // ---- lifecycle --------------------------------------------------------------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        sensors = getSystemService(SENSOR_SERVICE) as SensorManager
        locations = getSystemService(LOCATION_SERVICE) as LocationManager
        rangeKm = prefs.getInt("range", 50)

        val dp = resources.displayMetrics.density
        texture = TextureView(this)
        sky = OverlayView(this).apply {
            yawOffsetDeg = prefs.getFloat("yaw", 0f).toDouble()
            pitchOffsetDeg = prefs.getFloat("pitch", 0f).toDouble()
            onAlign = { y, p -> prefs.edit().putFloat("yaw", y.toFloat()).putFloat("pitch", p.toFloat()).apply() }
        }
        status = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 12f
            typeface = android.graphics.Typeface.MONOSPACE
            setShadowLayer(4 * dp, 0f, 0f, Color.BLACK)
            setPadding((14 * dp).toInt(), (36 * dp).toInt(), (14 * dp).toInt(), 0)
        }
        rangeBtn = pill("").apply { setOnClickListener { cycleRange() } }
        alignBtn = pill("Align").apply { setOnClickListener { toggleAlign() } }
        resetBtn = pill("Reset").apply {
            visibility = View.GONE
            setOnClickListener {
                sky.yawOffsetDeg = 0.0; sky.pitchOffsetDeg = 0.0
                prefs.edit().putFloat("yaw", 0f).putFloat("pitch", 0f).apply()
            }
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            addView(rangeBtn); addView(alignBtn); addView(resetBtn)
            setPadding(0, 0, 0, (28 * dp).toInt())
        }
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(texture, FrameLayout.LayoutParams(-1, -1))
            addView(sky, FrameLayout.LayoutParams(-1, -1))
            addView(status, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
            addView(bar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        }
        setContentView(root)
        updateRangeLabel()
        camera = CameraPreview(this, texture) { f -> sky.focalPx = f }
    }

    private fun pill(text: String): TextView {
        val dp = resources.displayMetrics.density
        return TextView(this).apply {
            this.text = text
            defaultFocusHighlightEnabled = false
            isFocusable = false
            setTextColor(Color.WHITE)
            textSize = 14f
            typeface = android.graphics.Typeface.create("monospace", android.graphics.Typeface.BOLD)
            setPadding((18 * dp).toInt(), (10 * dp).toInt(), (18 * dp).toInt(), (10 * dp).toInt())
            background = GradientDrawable().apply {
                cornerRadius = 22 * dp
                setColor(Color.argb(170, 8, 14, 22))
                setStroke((1 * dp).toInt(), Color.argb(140, 95, 212, 196))
            }
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply {
                marginStart = (6 * dp).toInt(); marginEnd = (6 * dp).toInt()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        val needed = arrayOf(Manifest.permission.CAMERA, Manifest.permission.ACCESS_FINE_LOCATION)
            .filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (needed.isNotEmpty()) {
            if (permissionDenied) return
            requestPermissions(needed.toTypedArray(), 1)
            status.text = "Overhead needs the camera and your location\nto show which aircraft you are looking at."
            return
        }
        startEverything()
    }

    override fun onPause() {
        super.onPause()
        resumed = false
        camera?.stop()
        sensors.unregisterListener(this)
        locations.removeUpdates(this)
        main.removeCallbacksAndMessages(null)
    }

    override fun onDestroy() {
        super.onDestroy()
        io.shutdownNow()
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        // On success onResume() runs right after this and starts everything.
        if (results.isEmpty() || results.any { it != PackageManager.PERMISSION_GRANTED }) {
            permissionDenied = true
            status.text = "Camera and location permission are required.\nGrant them in Settings › Apps › Overhead."
        }
    }

    private fun startEverything() {
        camera?.stop()
        camera?.start()

        val rv = sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        if (rv != null) sensors.registerListener(this, rv, SensorManager.SENSOR_DELAY_GAME)
        else status.text = "This phone has no rotation sensor."

        try {
            for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
                if (locations.isProviderEnabled(p)) {
                    locations.getLastKnownLocation(p)?.let { onLocationChanged(it) }
                    locations.requestLocationUpdates(p, 2000L, 5f, this)
                }
            }
        } catch (_: SecurityException) {}

        main.removeCallbacks(poll); main.post(poll)
        main.removeCallbacks(statusTick); main.post(statusTick)
    }

    // ---- data -------------------------------------------------------------------

    private val poll = object : Runnable {
        override fun run() {
            val loc = location
            if (loc != null) {
                val lat = loc.latitude; val lon = loc.longitude; val r = rangeKm
                io.execute {
                    try {
                        val res = AircraftSource.fetch(lat, lon, r)
                        main.post {
                            sky.aircraft = res.aircraft
                            provider = res.provider
                            fetchError = null
                            lastFetchMs = System.currentTimeMillis()
                        }
                    } catch (e: Exception) {
                        main.post { fetchError = e.message ?: e.javaClass.simpleName }
                    }
                }
            }
            main.postDelayed(this, if (loc == null) 1000L else 5000L)
        }
    }

    private val statusTick = object : Runnable {
        override fun run() {
            updateStatus()
            main.postDelayed(this, 1000L)
        }
    }

    private fun updateStatus() {
        val loc = location
        val sb = StringBuilder()
        if (loc == null) {
            sb.append("Waiting for a location fix…")
        } else {
            val n = sky.aircraft.size
            sb.append("$n aircraft within $rangeKm km")
            if (lastFetchMs > 0) {
                val ago = ((System.currentTimeMillis() - lastFetchMs) / 1000).toInt()
                sb.append(" · ${ago}s ago")
            }
            provider?.let { sb.append("\nlive data: ").append(it) }
            sb.append(String.format(Locale.ROOT, " · GPS ±%d m", loc.accuracy.roundToInt()))
            fetchError?.let { sb.append("\nno data: ").append(it) }
        }
        if (compassAccuracy <= SensorManager.SENSOR_STATUS_ACCURACY_LOW) {
            sb.append("\nCompass is unsure: wave the phone in a figure 8")
        }
        status.text = sb
    }

    override fun onLocationChanged(loc: Location) {
        val prev = location
        // Keep a GPS fix over a coarser network one unless the GPS fix is stale.
        if (prev != null && loc.accuracy > prev.accuracy * 2 && loc.time - prev.time < 30_000) return
        val first = prev == null
        location = loc
        val alt = if (loc.hasAltitude()) loc.altitude else 0.0
        sky.observer = Triple(loc.latitude, loc.longitude, alt)
        sky.declinationDeg = GeomagneticField(
            loc.latitude.toFloat(), loc.longitude.toFloat(), alt.toFloat(), System.currentTimeMillis()
        ).declination.toDouble()
        if (first) { main.removeCallbacks(poll); main.post(poll) }
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}

    // ---- sensors ----------------------------------------------------------------

    private val raw = FloatArray(9)

    override fun onSensorChanged(e: SensorEvent) {
        if (e.sensor.type != Sensor.TYPE_ROTATION_VECTOR) return
        SensorManager.getRotationMatrixFromVector(raw, e.values)
        if (!haveRotation) {
            raw.copyInto(smoothed); haveRotation = true
        } else {
            // Light low-pass: steadies the labels without making them lag much.
            for (i in 0 until 9) smoothed[i] += 0.25f * (raw[i] - smoothed[i])
        }
        if (sky.rotation == null) {
            sky.rotation = smoothed
            sky.postInvalidateOnAnimation()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {
        compassAccuracy = accuracy
    }

    // ---- buttons ----------------------------------------------------------------

    private fun cycleRange() {
        val i = ranges.indexOf(rangeKm)
        rangeKm = ranges[(i + 1) % ranges.size]
        prefs.edit().putInt("range", rangeKm).apply()
        updateRangeLabel()
        main.removeCallbacks(poll); main.post(poll)
    }

    private fun updateRangeLabel() { rangeBtn.text = "$rangeKm km" }

    private fun toggleAlign() {
        sky.aligning = !sky.aligning
        alignBtn.text = if (sky.aligning) "Done" else "Align"
        resetBtn.visibility = if (sky.aligning) View.VISIBLE else View.GONE
    }
}
