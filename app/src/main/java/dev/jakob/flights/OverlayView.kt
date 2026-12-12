package dev.jakob.flights

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Draws the horizon, compass points and aircraft labels over the camera
 * picture. All placement goes through [project], which turns a direction in
 * the world into a point on screen using the phone's orientation.
 */
class OverlayView(context: Context) : View(context) {

    // ---- state pushed in by MainActivity ------------------------------------

    /** Device-to-world rotation (world = magnetic East/North/Up), row-major 3x3. */
    var rotation: FloatArray? = null
    /** Magnetic declination at the observer, degrees east of true north. */
    var declinationDeg = 0.0
    var observer: Triple<Double, Double, Double>? = null
    var aircraft: List<Aircraft> = emptyList()
    var focalPx = 0f
    var yawOffsetDeg = 0.0
    var pitchOffsetDeg = 0.0
    var aligning = false
    /** Called with the new offsets while the user drags in align mode. */
    var onAlign: ((Double, Double) -> Unit)? = null

    var selectedHex: String? = null
    /** The aircraft the user searched for: always shown, wherever it is. */
    var trackedHex: String? = null

    // ---- drawing tools ------------------------------------------------------

    private val dp = resources.displayMetrics.density
    private val mono = Typeface.create("monospace", Typeface.NORMAL)
    private val monoBold = Typeface.create("monospace", Typeface.BOLD)

    private val horizonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(150, 230, 240, 255); strokeWidth = 1.2f * dp; style = Paint.Style.STROKE
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(170, 230, 240, 255); strokeWidth = 1.2f * dp
    }
    private val cardinalPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(220, 255, 255, 255); textSize = 13 * dp; typeface = monoBold
        textAlign = Paint.Align.CENTER; setShadowLayer(3 * dp, 0f, 0f, Color.BLACK)
    }
    private val markerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2 * dp
    }
    private val leaderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1.2f * dp }
    private val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(185, 8, 14, 22) }
    private val cardEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.2f * dp }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 14 * dp; typeface = monoBold
    }
    private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(215, 220, 230, 240); textSize = 11.5f * dp; typeface = mono
    }
    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val edgeText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 10.5f * dp; typeface = mono; setShadowLayer(3 * dp, 0f, 0f, Color.BLACK)
    }
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 2 * dp
    }
    private val panelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(225, 8, 14, 22) }
    private val reticlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(120, 255, 255, 255); style = Paint.Style.STROKE; strokeWidth = 1 * dp
    }
    private val alignPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(255, 181, 71); textSize = 14 * dp; typeface = monoBold
        textAlign = Paint.Align.CENTER; setShadowLayer(3 * dp, 0f, 0f, Color.BLACK)
    }

    /** Colour by altitude band, so low traffic near an airport stands out from airliners at cruise. */
    private fun altColor(altM: Double): Int = when {
        altM < 1500 -> Color.rgb(255, 122, 89)    // coral: approach / departure
        altM < 6000 -> Color.rgb(255, 196, 82)    // amber: climbing / descending
        else -> Color.rgb(95, 212, 196)           // teal: cruise
    }

    // ---- projection -----------------------------------------------------------

    private class Projected(val x: Float, val y: Float, val inFront: Boolean, val dirX: Float, val dirY: Float)

    /** Projects a direction given in true East/North/Up onto the screen. */
    private fun project(e: Double, n: Double, u: Double): Projected? {
        val r = rotation ?: return null
        if (focalPx <= 0f) return null
        // True north -> magnetic north (+ user alignment), since the rotation vector is magnetic.
        val d = Math.toRadians(declinationDeg + yawOffsetDeg)
        val me = e * cos(d) - n * sin(d)
        val mn = n * cos(d) + e * sin(d)
        // World -> device is the transpose of the device -> world matrix.
        var dx = r[0] * me + r[3] * mn + r[6] * u
        var dy = r[1] * me + r[4] * mn + r[7] * u
        var dz = r[2] * me + r[5] * mn + r[8] * u
        // User pitch alignment: rotate about the device X axis.
        if (pitchOffsetDeg != 0.0) {
            val p = Math.toRadians(pitchOffsetDeg)
            val ny = dy * cos(p) - dz * sin(p)
            val nz = dy * sin(p) + dz * cos(p)
            dy = ny; dz = nz
        }
        val cx = width / 2f
        val cy = height / 2f
        val len = hypot(dx, dy).coerceAtLeast(1e-9)
        val dirX = (dx / len).toFloat()
        val dirY = (-dy / len).toFloat()
        if (dz >= -1e-6) return Projected(0f, 0f, false, dirX, dirY)   // behind the camera
        val x = cx + focalPx * (dx / -dz).toFloat()
        val y = cy - focalPx * (dy / -dz).toFloat()
        return Projected(x, y, true, dirX, dirY)
    }

    private fun onScreen(p: Projected, margin: Float = 0f) =
        p.inFront && p.x >= -margin && p.x <= width + margin && p.y >= -margin && p.y <= height + margin

    // ---- drawing --------------------------------------------------------------

    private class Hit(val hex: String, val rect: RectF)
    private val hits = ArrayList<Hit>()

    override fun onDraw(canvas: Canvas) {
        hits.clear()
        drawHorizon(canvas)
        val obs = observer
        if (obs != null) drawAircraft(canvas, obs)
        drawReticle(canvas)
        if (aligning) {
            canvas.drawText("Drag to line up a label with its plane", width / 2f, height * 0.18f, alignPaint)
        }
        if (rotation != null) postInvalidateOnAnimation()
    }

    private fun drawReticle(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f; val s = 10 * dp
        c.drawLine(cx - s, cy, cx - s / 3, cy, reticlePaint)
        c.drawLine(cx + s / 3, cy, cx + s, cy, reticlePaint)
        c.drawLine(cx, cy - s, cx, cy - s / 3, reticlePaint)
        c.drawLine(cx, cy + s / 3, cx, cy + s, reticlePaint)
    }

    private val horizonPath = Path()

    private fun drawHorizon(c: Canvas) {
        horizonPath.reset()
        var penDown = false
        var az = 0.0
        while (az <= 360.0) {
            val a = Math.toRadians(az)
            val p = project(sin(a), cos(a), 0.0)
            if (p != null && onScreen(p, width.toFloat())) {
                if (penDown) horizonPath.lineTo(p.x, p.y) else horizonPath.moveTo(p.x, p.y)
                penDown = true
            } else penDown = false
            az += 2.0
        }
        c.drawPath(horizonPath, horizonPaint)

        val names = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
        for (deg in 0 until 360 step 15) {
            val a = Math.toRadians(deg.toDouble())
            val p = project(sin(a), cos(a), 0.0) ?: continue
            if (!onScreen(p)) continue
            val major = deg % 45 == 0
            val len = if (major) 9 * dp else 5 * dp
            c.drawLine(p.x, p.y - len, p.x, p.y + len, tickPaint)
            val label = if (major) names[deg / 45] else if (deg % 30 == 0) "$deg" else null
            if (label != null) {
                cardinalPaint.textSize = (if (major) 13 else 10) * dp
                c.drawText(label, p.x, p.y + len + cardinalPaint.textSize + 2 * dp, cardinalPaint)
            }
        }
    }

    private class Item(val a: Aircraft, val enu: Enu, val p: Projected, val alt: Double)

    private fun drawAircraft(c: Canvas, obs: Triple<Double, Double, Double>) {
        val now = System.currentTimeMillis()
        val items = aircraft.mapNotNull { a ->
            val (la, lo, al) = a.extrapolated(now)
            val enu = Geo.enu(obs.first, obs.second, obs.third, la, lo, al)
            if (enu.elevationDeg < -3 && a.hex != trackedHex) return@mapNotNull null
            val p = project(enu.e, enu.n, enu.u) ?: return@mapNotNull null
            Item(a, enu, p, al)
        }.sortedBy { it.enu.slantDistance }

        val placed = ArrayList<RectF>()
        val offscreen = ArrayList<Item>()
        // Draw far ones first so near ones end up on top, but place near ones first so they get the best spots.
        val drawn = ArrayList<Pair<Item, RectF>>()
        for (it in items) {
            if (!onScreen(it.p, 20 * dp)) { offscreen += it; continue }
            val rect = placeCard(it, placed)
            placed += rect
            drawn += it to rect
        }
        for ((it, rect) in drawn.asReversed()) drawCard(c, it, rect)
        val (mine, others) = offscreen.partition { it.a.hex == trackedHex }
        drawOffscreen(c, mine + others.take(10), placed)

        val sel = items.firstOrNull { it.a.hex == selectedHex }
        if (selectedHex != null && sel == null) selectedHex = null
        if (sel != null) drawDetails(c, sel)
    }

    private fun lines(it: Item): Pair<String, String> {
        val title = buildString {
            append(it.a.label)
            it.a.type?.let { t -> append("  "); append(t) }
        }
        val km = it.enu.groundDistance / 1000
        val dist = if (km < 10) String.format(Locale.ROOT, "%.1f km", km) else "${km.roundToInt()} km"
        val alt = "${(it.alt / 10).roundToInt() * 10} m"
        val spd = it.a.speedMps?.let { s -> " · ${(s * 3.6).roundToInt()} km/h" } ?: ""
        return title to "$alt · $dist$spd"
    }

    private fun placeCard(it: Item, placed: List<RectF>): RectF {
        val (t, s) = lines(it)
        val w = maxOf(titlePaint.measureText(t), subPaint.measureText(s)) + 16 * dp
        val h = 40 * dp
        val left = (it.p.x - w / 2).coerceIn(6 * dp, (width - w - 6 * dp).coerceAtLeast(6 * dp))
        val r = RectF(left, it.p.y - 34 * dp - h, left + w, it.p.y - 34 * dp)
        var tries = 0
        while (tries < 8 && placed.any { o -> RectF.intersects(o, r) }) {
            r.offset(0f, -(h + 4 * dp)); tries++
        }
        return r
    }

    private fun drawCard(c: Canvas, it: Item, r: RectF) {
        val col = altColor(it.alt)
        val selected = it.a.hex == selectedHex
        markerPaint.color = col
        val rad = (if (selected) 11 else 8) * dp
        c.drawCircle(it.p.x, it.p.y, rad, markerPaint)
        if (it.a.hex == trackedHex) {
            val pulse = ((System.currentTimeMillis() % 1200) / 1200f)
            trackPaint.alpha = (255 * (1 - pulse)).toInt()
            c.drawCircle(it.p.x, it.p.y, rad + (6 + 14 * pulse) * dp, trackPaint)
        }
        // A short tick showing which way the aircraft is heading across the sky.
        drawHeadingTick(c, it, col)
        leaderPaint.color = Color.argb(170, Color.red(col), Color.green(col), Color.blue(col))
        c.drawLine(it.p.x, it.p.y - rad, it.p.x.coerceIn(r.left + 6 * dp, r.right - 6 * dp), r.bottom, leaderPaint)
        c.drawRoundRect(r, 6 * dp, 6 * dp, cardPaint)
        cardEdge.color = col
        cardEdge.strokeWidth = (if (selected) 2.4f else 1.2f) * dp
        c.drawRoundRect(r, 6 * dp, 6 * dp, cardEdge)
        val (t, s) = lines(it)
        c.drawText(t, r.left + 8 * dp, r.top + 17 * dp, titlePaint)
        c.drawText(s, r.left + 8 * dp, r.top + 33 * dp, subPaint)
        hits += Hit(it.a.hex, RectF(r).apply { union(it.p.x - 20 * dp, it.p.y - 20 * dp); union(it.p.x + 20 * dp, it.p.y + 20 * dp) })
    }

    private fun drawHeadingTick(c: Canvas, it: Item, col: Int) {
        val obs = observer ?: return
        val trk = it.a.trackDeg ?: return
        // Direction to a point 2 km further along track, relative to the current spot.
        val now = System.currentTimeMillis()
        val (cla, clo, _) = it.a.extrapolated(now)
        val (fla, flo) = Geo.offset(cla, clo, trk, 2000.0)
        val fwd = Geo.enu(obs.first, obs.second, obs.third, fla, flo, it.alt)
        val p2 = project(fwd.e, fwd.n, fwd.u) ?: return
        if (!p2.inFront) return
        val dx = p2.x - it.p.x; val dy = p2.y - it.p.y
        val l = hypot(dx, dy)
        if (l < 1f) return
        val ux = dx / l; val uy = dy / l
        markerPaint.color = col
        c.drawLine(it.p.x + ux * 8 * dp, it.p.y + uy * 8 * dp, it.p.x + ux * 20 * dp, it.p.y + uy * 20 * dp, markerPaint)
    }

    private val arrow = Path()

    private fun drawOffscreen(c: Canvas, list: List<Item>, cards: List<RectF>) {
        val cx = width / 2f; val cy = height / 2f
        val inset = 22 * dp
        val top = 110 * dp      // keep clear of the status text
        val bottom = 100 * dp   // and of the buttons
        val taken = ArrayList<RectF>(cards)
        for (it in list) {
            val dx = it.p.dirX; val dy = it.p.dirY
            // Walk from the centre along the direction until we hit the border.
            val tx = if (abs(dx) > 1e-4) (cx - inset) / abs(dx) else Float.MAX_VALUE
            val ty = if (dy < -1e-4) (cy - top) / -dy else if (dy > 1e-4) (cy - bottom) / dy else Float.MAX_VALUE
            val t = minOf(tx, ty)
            val x = cx + dx * t; val y = cy + dy * t
            val col = altColor(it.alt)
            val tracked = it.a.hex == trackedHex
            edgePaint.color = if (tracked) Color.WHITE
                else Color.argb(200, Color.red(col), Color.green(col), Color.blue(col))
            val ang = atan2(dy, dx)
            val s = (if (tracked) 14 else 8) * dp
            arrow.reset()
            arrow.moveTo(x + cos(ang) * s, y + sin(ang) * s)
            arrow.lineTo(x + cos(ang + 2.5f) * s, y + sin(ang + 2.5f) * s)
            arrow.lineTo(x + cos(ang - 2.5f) * s, y + sin(ang - 2.5f) * s)
            arrow.close()
            c.drawPath(arrow, edgePaint)

            val km = (it.enu.groundDistance / 1000).roundToInt()
            val text = if (tracked) "▶ ${it.a.label} $km km" else "${it.a.label} $km km"
            val tw = edgeText.measureText(text)
            val th = 14 * dp
            // Label sits inward from the arrow; slide it along the edge until it is free.
            var lx = when {
                x < cx - 40 * dp -> x + 12 * dp
                x > cx + 40 * dp -> x - 12 * dp - tw
                else -> x - tw / 2
            }
            lx = lx.coerceIn(4 * dp, width - tw - 4 * dp)
            var ly = if (y > cy) y - 14 * dp else y + 20 * dp
            val r = RectF(lx, ly - th + 3 * dp, lx + tw, ly + 3 * dp)
            var tries = 0
            val step = if (y > cy) -th else th
            while (tries < 6 && taken.any { o -> RectF.intersects(o, r) }) {
                r.offset(0f, step); ly += step; tries++
            }
            if (tries == 6) continue
            taken += r
            edgeText.color = if (tracked) Color.WHITE else col
            edgeText.textAlign = Paint.Align.LEFT
            c.drawText(text, lx, ly, edgeText)
        }
    }

    private fun drawDetails(c: Canvas, it: Item) {
        val a = it.a
        val col = altColor(it.alt)
        val rows = ArrayList<Pair<String, String>>()
        a.registration?.let { rows += "Registration" to it }
        (a.description ?: a.type)?.let { rows += "Aircraft" to it }
        rows += "Altitude" to "${(it.alt / 10).roundToInt() * 10} m"
        a.vertRateMps?.let { v ->
            val arrowCh = if (v > 0.5) "▲" else if (v < -0.5) "▼" else "–"
            rows += "Vertical" to String.format(Locale.ROOT, "%s %.1f m/s", arrowCh, abs(v))
        }
        a.speedMps?.let { rows += "Speed" to "${(it * 3.6).roundToInt()} km/h" }
        a.trackDeg?.let { rows += "Track" to "${it.roundToInt()}°" }
        rows += "Distance" to String.format(Locale.ROOT, "%.1f km (line of sight %.1f km)",
            it.enu.groundDistance / 1000, it.enu.slantDistance / 1000)
        rows += "Look" to String.format(Locale.ROOT, "%d° az, %.1f° up",
            it.enu.azimuthDeg.roundToInt(), it.enu.elevationDeg)
        a.squawk?.let { rows += "Squawk" to it }
        rows += "ICAO" to a.hex.uppercase(Locale.ROOT)

        val pad = 14 * dp
        val rowH = 19 * dp
        val h = pad * 2 + 24 * dp + rows.size * rowH
        val bottomGap = 90 * dp
        val r = RectF(12 * dp, height - bottomGap - h, width - 12 * dp, height - bottomGap)
        c.drawRoundRect(r, 12 * dp, 12 * dp, panelPaint)
        cardEdge.color = col; cardEdge.strokeWidth = 1.5f * dp
        c.drawRoundRect(r, 12 * dp, 12 * dp, cardEdge)
        titlePaint.textSize = 18 * dp
        c.drawText(a.label, r.left + pad, r.top + pad + 16 * dp, titlePaint)
        titlePaint.textSize = 14 * dp
        var y = r.top + pad + 24 * dp + rowH - 4 * dp
        for ((k, v) in rows) {
            subPaint.color = Color.argb(150, 220, 230, 240)
            c.drawText(k, r.left + pad, y, subPaint)
            subPaint.color = Color.argb(235, 235, 242, 250)
            c.drawText(v, r.left + pad + 105 * dp, y, subPaint)
            y += rowH
        }
        subPaint.color = Color.argb(215, 220, 230, 240)
        hits += Hit(a.hex, r)
    }

    // ---- touch ----------------------------------------------------------------

    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var dragging = false

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; lastX = e.x; lastY = e.y; dragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (hypot(e.x - downX, e.y - downY) > 12 * dp) dragging = true
                if (aligning && dragging && focalPx > 0) {
                    val degPerPx = Math.toDegrees(1.0 / focalPx)
                    // Dragging the picture right means the labels should move right too.
                    yawOffsetDeg -= (e.x - lastX) * degPerPx
                    pitchOffsetDeg -= (e.y - lastY) * degPerPx
                    onAlign?.invoke(yawOffsetDeg, pitchOffsetDeg)
                }
                lastX = e.x; lastY = e.y
            }
            MotionEvent.ACTION_UP -> {
                if (!dragging) {
                    val hit = hits.lastOrNull { it.rect.contains(e.x, e.y) }
                    selectedHex = if (hit == null || hit.hex == selectedHex) null
                        else hit.hex
                    performClick()
                }
            }
        }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }
}
