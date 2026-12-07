package com.example.gameloop

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONArray
import org.json.JSONObject
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class BotEngine(private val ctx: Context, private val screenW: Int, private val screenH: Int) {

    companion object {
        private val STATE_ORDER = listOf("END_SCREEN", "IN_MATCH", "LOADING", "LOBBY")
        private val DRAWABLES = linkedMapOf(
            "END_SCREEN" to listOf("end", "popup"),
            "IN_MATCH" to listOf("in_match"),
            "LOADING" to listOf("loading"),
            "LOBBY" to listOf("lobby"),
            "START" to listOf("start"),
            "CLOSE" to listOf("close")
        )
    }

    var intervalMs = 2000L
    var threshold = 0.80
    var confirmFrames = 2
    var tapCooldownMs = 8000L
    var idleIntervalMs = 60_000L
    var goalSeconds = 6 * 3600L

    // fallback points in pixels, used when a template is missing
    var startPoint: Pair<Int, Int>? = null
    var closePoint: Pair<Int, Int>? = null
    var idleJumpPoint: Pair<Int, Int>? = null

    private val templates = LinkedHashMap<String, MutableList<Pair<String, Mat>>>()
    private val progressFile = File(ctx.filesDir, "progress.json")

    private var state = "UNKNOWN"
    private var candidate = ""
    private var streak = 0
    private var matchStart = 0L
    private var lastTap = 0L
    private var lastIdle = 0L
    private var lastStatus = 0L

    private var totalSeconds = 0.0
    private var games = 0
    private var day = ""
    private var daySeconds = 0.0
    private var dayGames = 0
    private val history = ArrayList<Double>()

    init {
        OpenCVLoader.initLocal()
        loadTemplates()
        loadProgress()
        val summary = templates.entries.joinToString(" ") { it.key + "=" + it.value.size }
        Bus.log("الشاشة " + screenW + "x" + screenH + " | القوالب: " + summary)
    }

    private fun loadTemplates() {
        for ((name, res) in DRAWABLES) {
            val out = ArrayList<Pair<String, Mat>>()
            for (r in res) {
                val id = ctx.resources.getIdentifier(r, "drawable", ctx.packageName)
                if (id == 0) continue
                val bmp = BitmapFactory.decodeResource(ctx.resources, id) ?: continue
                val mat = Mat()
                Utils.bitmapToMat(bmp, mat)
                Imgproc.cvtColor(mat, mat, Imgproc.COLOR_RGBA2GRAY)
                out.add(r to mat)
                bmp.recycle()
            }
            templates[name] = out
        }
    }

    private fun loadProgress() {
        day = today()
        if (!progressFile.exists()) return
        try {
            val o = JSONObject(progressFile.readText())
            totalSeconds = o.optDouble("totalSeconds", 0.0)
            games = o.optInt("games", 0)
            if (o.optString("day") == day) {
                daySeconds = o.optDouble("daySeconds", 0.0)
                dayGames = o.optInt("dayGames", 0)
            }
            val arr = o.optJSONArray("history")
            if (arr != null) {
                for (i in 0 until arr.length()) history.add(arr.getDouble(i))
            }
        } catch (e: Exception) {
            Bus.log("progress.json تالف، بدأنا من جديد")
        }
    }

    private fun saveProgress() {
        try {
            val o = JSONObject()
            o.put("totalSeconds", totalSeconds)
            o.put("games", games)
            o.put("day", day)
            o.put("daySeconds", daySeconds)
            o.put("dayGames", dayGames)
            o.put("history", JSONArray(history.takeLast(200)))
            o.put("updated", System.currentTimeMillis())
            progressFile.writeText(o.toString())
        } catch (e: Exception) {
            Bus.log("مش قادر أحفظ: " + (e.message ?: ""))
        }
    }

    fun onFrame(bmp: Bitmap) {
        val gray = Mat()
        try {
            Utils.bitmapToMat(bmp, gray)
            Imgproc.cvtColor(gray, gray, Imgproc.COLOR_RGBA2GRAY)
            tick(gray)
        } catch (e: Exception) {
            Bus.log("خطأ في التحليل: " + (e.message ?: ""))
        } finally {
            gray.release()
        }
    }

    private fun tick(gray: Mat) {
        val now = System.currentTimeMillis()
        val raw = detect(gray)

        if (raw == candidate) {
            streak++
        } else {
            candidate = raw
            streak = 1
        }

        if (streak >= confirmFrames && raw != state) {
            val previous = state
            state = raw
            Bus.log("الحالة: " + previous + " -> " + state)

            if (previous == "IN_MATCH" && matchStart > 0) {
                val elapsed = (now - matchStart) / 1000.0
                matchStart = 0
                if (elapsed >= 5.0) {
                    totalSeconds += elapsed
                    daySeconds += elapsed
                    games++
                    dayGames++
                    history.add(elapsed)
                    saveProgress()
                    Bus.log("خلصت جيم في " + fmt(elapsed) + " | اليوم " + fmt(daySeconds) + " | جيمات " + dayGames)
                }
            }
            if (state == "IN_MATCH") {
                matchStart = now
                lastIdle = now
            }
        }

        when (state) {
            "LOBBY" -> if (now - lastTap >= tapCooldownMs) {
                val hit = bestMatch(gray, templates["START"] ?: emptyList())
                val p = hit?.let { Pair(it.first, it.second) } ?: startPoint
                if (p != null && tap(p.first, p.second)) {
                    lastTap = now
                    Bus.log("ضغطت ابدأ")
                }
            }
            "END_SCREEN" -> if (now - lastTap >= tapCooldownMs) {
                val hit = bestMatch(gray, templates["CLOSE"] ?: emptyList())
                val p = hit?.let { Pair(it.first, it.second) } ?: closePoint
                if (p != null && tap(p.first, p.second)) {
                    lastTap = now
                    Bus.log("ضغطت خروج")
                }
            }
            "IN_MATCH" -> if (now - lastIdle >= idleIntervalMs) {
                idleJumpPoint?.let { tap(it.first, it.second) }
                lastIdle = now
                Bus.log("حركة ضد الخمول")
            }
        }

        if (now - lastStatus >= 30_000L) {
            lastStatus = now
            printStatus()
            saveProgress()
        }
    }

    private fun detect(gray: Mat): String {
        for (s in STATE_ORDER) {
            if (bestMatch(gray, templates[s] ?: emptyList()) != null) return s
        }
        return "UNKNOWN"
    }

    private fun bestMatch(gray: Mat, list: List<Pair<String, Mat>>): Triple<Int, Int, Double>? {
        var best: Triple<Int, Int, Double>? = null
        for (entry in list) {
            val tpl = entry.second
            if (tpl.rows() > gray.rows() || tpl.cols() > gray.cols()) continue
            val res = Mat()
            Imgproc.matchTemplate(gray, tpl, res, Imgproc.TM_CCOEFF_NORMED)
            val mm = Core.minMaxLoc(res)
            res.release()
            val current = best
            if (current == null || mm.maxVal > current.third) {
                best = Triple(
                    mm.maxLoc.x.toInt() + tpl.cols() / 2,
                    mm.maxLoc.y.toInt() + tpl.rows() / 2,
                    mm.maxVal
                )
            }
        }
        val found = best ?: return null
        return if (found.third >= threshold) found else null
    }

    private fun tap(x: Int, y: Int): Boolean {
        val svc = AutoService.instance ?: return false
        return svc.tap(x.toFloat(), y.toFloat())
    }

    private fun printStatus() {
        val avg = if (history.isEmpty()) 0.0 else history.takeLast(10).average()
        val inMatch = if (matchStart > 0) (System.currentTimeMillis() - matchStart) / 1000.0 else 0.0
        val doneToday = daySeconds + inMatch
        val pct = if (goalSeconds > 0) doneToday * 100.0 / goalSeconds else 0.0
        val left = (goalSeconds - doneToday).coerceAtLeast(0.0)

        val sb = StringBuilder()
        sb.append("الحالة: ").append(state)
        if (matchStart > 0) {
            sb.append(" | الجيم: ").append(fmt(inMatch))
            if (avg > 0) {
                sb.append(" (متوسط ").append(fmt(avg))
                sb.append("، باقي ~").append(fmt((avg - inMatch).coerceAtLeast(0.0))).append(")")
            }
        }
        sb.append("\nاليوم: ").append(fmt(doneToday)).append(" / ").append(fmt(goalSeconds.toDouble()))
        sb.append(" (").append(String.format(Locale.US, "%.1f", pct)).append("%)")
        sb.append(" | باقي ").append(fmt(left))
        sb.append("\nجيمات: ").append(dayGames).append(" النهارده، ").append(games).append(" إجمالي")
        Bus.log(sb.toString())
    }

    fun shutdown() {
        if (matchStart > 0) {
            val elapsed = (System.currentTimeMillis() - matchStart) / 1000.0
            if (elapsed >= 5.0) {
                totalSeconds += elapsed
                daySeconds += elapsed
            }
            matchStart = 0
        }
        saveProgress()
    }

    private fun fmt(sec: Double): String {
        val s = sec.toLong().coerceAtLeast(0L)
        val h = s / 3600
        val m = (s % 3600) / 60
        val ss = s % 60
        return when {
            h > 0 -> h.toString() + "h " + m + "m"
            m > 0 -> m.toString() + "m " + ss + "s"
            else -> ss.toString() + "s"
        }
    }

    private fun today(): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
}
