package com.smartlife.manager

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.*
import android.net.Uri
import android.text.TextPaint
import android.text.TextUtils
import android.util.Base64
import android.widget.RemoteViews
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.min

/** تخزين لقطة الويدجت (إعدادات + بيانات) القادمة من الواجهة، وربط كل ويدجت في الشاشة الرئيسية بويدجت من التطبيق. */
object WidgetStore {
    private fun p(c: Context) = c.getSharedPreferences("slm_widgets", Context.MODE_PRIVATE)
    fun saveSnap(c: Context, json: String) { p(c).edit().putString("snap", json).apply() }
    fun snap(c: Context): JSONObject = try { JSONObject(p(c).getString("snap", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }
    private fun map(c: Context): JSONObject = try { JSONObject(p(c).getString("map", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }
    fun mapped(c: Context, appWidgetId: Int): String? = map(c).optString(appWidgetId.toString()).ifEmpty { null }
    fun setMap(c: Context, appWidgetId: Int, wid: String) { p(c).edit().putString("map", map(c).put(appWidgetId.toString(), wid).toString()).apply() }
    fun unmap(c: Context, appWidgetId: Int) { val m = map(c); m.remove(appWidgetId.toString()); p(c).edit().putString("map", m.toString()).apply() }
    fun hasWidget(c: Context, wid: String): Boolean {
        val a = snap(c).optJSONArray("wg") ?: return false
        for (i in 0 until a.length()) if (a.getJSONObject(i).optString("id") == wid) return true
        return false
    }
    fun setPendingPin(c: Context, wid: String) { p(c).edit().putString("pin", wid + "|" + System.currentTimeMillis()).apply() }
    fun takePendingPin(c: Context): String? {
        val v = p(c).getString("pin", null) ?: return null
        p(c).edit().remove("pin").apply()
        val a = v.split("|")
        return if (a.size == 2 && System.currentTimeMillis() - (a[1].toLongOrNull() ?: 0L) < 180_000L) a[0] else null
    }
    fun fontFile(c: Context, id: String) = File(File(c.filesDir, "fonts"), id.replace(Regex("[^A-Za-z0-9]"), "") + ".ttf")
    fun saveFont(c: Context, id: String, b64: String) {
        val f = fontFile(c, id); f.parentFile?.mkdirs(); f.writeBytes(Base64.decode(b64, Base64.DEFAULT))
    }
    fun deleteFont(c: Context, id: String) { fontFile(c, id).delete() }
}

/** يرسم الويدجت بـ Canvas مباشرة (خطوط مخصصة، تدرج، شفافية، زوايا، توهج…) ثم يضعه في RemoteViews. */
object WidgetRenderer {
    private val AR = arrayOf("الأحد", "الاثنين", "الثلاثاء", "الأربعاء", "الخميس", "الجمعة", "السبت")
    private val MON = arrayOf("يناير", "فبراير", "مارس", "أبريل", "مايو", "يونيو", "يوليو", "أغسطس", "سبتمبر", "أكتوبر", "نوفمبر", "ديسمبر")
    private val SH = arrayOf("كانون الثاني", "شباط", "آذار", "نيسان", "أيار", "حزيران", "تموز", "آب", "أيلول", "تشرين الأول", "تشرين الثاني", "كانون الأول")
    private val WKF = arrayOf("أحد", "اثنين", "ثلاثاء", "أربعاء", "خميس", "جمعة", "سبت")
    const val ACT_TICK = "com.smartlife.manager.WG_TICK"
    private val WK = arrayOf("ح", "ن", "ث", "ر", "خ", "ج", "س")
    private val YMD = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    fun updateAll(c: Context) {
        val m = AppWidgetManager.getInstance(c)
        for (cls in listOf(Wg2x2::class.java, Wg4x1::class.java, Wg4x2::class.java))
            for (id in m.getAppWidgetIds(ComponentName(c, cls))) update(c, m, id)
        scheduleTick(c)
    }

    /** تحديث غير مُوقِظ للجهاز (RTC وليس RTC_WAKEUP): لا يستهلك بطارية إذ لا ينفَّذ إلا والشاشة تعمل. دقيقة للساعة/الصلاة، وكل ربع ساعة لغيرها. */
    fun scheduleTick(c: Context) {
        val m = AppWidgetManager.getInstance(c)
        val ids = listOf(Wg2x2::class.java, Wg4x1::class.java, Wg4x2::class.java).flatMap { cls -> m.getAppWidgetIds(ComponentName(c, cls)).toList() }
        val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = PendingIntent.getBroadcast(c, 77, Intent(c, Wg2x2::class.java).setAction(ACT_TICK), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        if (ids.isEmpty()) { am.cancel(pi); return }
        val wl = WidgetStore.snap(c).optJSONArray("wg")
        var minute = false
        for (id in ids) {
            val wid = WidgetStore.mapped(c, id) ?: continue
            if (wl != null) for (i in 0 until wl.length()) {
                val o = wl.getJSONObject(i)
                if (o.optString("id") == wid && o.optString("type") in setOf("clock", "prayer", "triplep")) minute = true
            }
        }
        val cal = Calendar.getInstance()
        if (minute) { cal.add(Calendar.MINUTE, 1); cal.set(Calendar.SECOND, 1) }
        else { cal.add(Calendar.MINUTE, 15 - cal.get(Calendar.MINUTE) % 15); cal.set(Calendar.SECOND, 5) }
        am.set(AlarmManager.RTC, cal.timeInMillis, pi)
    }

    fun update(c: Context, m: AppWidgetManager, id: Int) {
        val snap = WidgetStore.snap(c)
        val wid = WidgetStore.mapped(c, id)
        var w: JSONObject? = null
        val wl = snap.optJSONArray("wg")
        if (wl != null && wid != null) for (i in 0 until wl.length()) if (wl.getJSONObject(i).optString("id") == wid) w = wl.getJSONObject(i)
        val o = m.getAppWidgetOptions(id)
        val d = c.resources.displayMetrics.density
        val port = c.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
        val wdp = o.getInt(if (port) AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH else AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 160)
        val hdp = o.getInt(if (port) AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT else AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 160)
        val wp = (wdp * d).toInt().coerceIn(120, 1300)
        val hp = (hdp * d).toInt().coerceIn(60, 1000)
        val rv = RemoteViews(c.packageName, R.layout.wg_view)
        val bmp = try { if (w != null) draw(c, w, snap, wp, hp) else placeholder(c, wp, hp) } catch (e: Exception) { placeholder(c, wp, hp) }
        rv.setImageViewBitmap(R.id.wg_img, bmp)
        clickPi(c, id, w)?.let { rv.setOnClickPendingIntent(R.id.wg_img, it) }
        m.updateAppWidget(id, rv)
    }

    private fun clickPi(c: Context, id: Int, w: JSONObject?): PendingIntent? {
        val fl = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        if (w == null) {   // غير مربوط: الضغط يفتح شاشة الاختيار
            return PendingIntent.getActivity(c, id, Intent(c, MainActivity::class.java).setAction(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), fl)
        }
        val tap = w.optJSONObject("tap")
        val t = tap?.optString("t") ?: "none"
        val v = tap?.optString("v") ?: ""
        val appIntent = Intent(c, MainActivity::class.java).putExtra("page", "wg")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val i: Intent? = when (t) {
            "none" -> null
            "app" -> c.packageManager.getLaunchIntentForPackage(v)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) ?: appIntent
            "url" -> if (v.startsWith("http://") || v.startsWith("https://"))
                Intent(Intent.ACTION_VIEW, Uri.parse(v)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) else appIntent
            else -> appIntent
        }
        return i?.let { PendingIntent.getActivity(c, id, it, fl) }
    }

    private fun placeholder(c: Context, W: Int, H: Int): Bitmap {
        val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        val d = c.resources.displayMetrics.density
        cv.drawRoundRect(RectF(0f, 0f, W.toFloat(), H.toFloat()), 24 * d, 24 * d, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF14161F.toInt() })
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 14 * d; textAlign = Paint.Align.CENTER }
        cv.drawText("اضغط لاختيار ويدجت", W / 2f, H / 2f, p)
        return bmp
    }

    // ---------------- الرسم ----------------
    private fun col(s: String?, def: Int): Int = try { Color.parseColor(s) } catch (e: Exception) { def }

    private fun typeface(c: Context, v: String?): Typeface {
        val s = v ?: "0"
        if (s.startsWith("f:")) {
            val f = WidgetStore.fontFile(c, s.substring(2))
            if (f.exists()) try { return Typeface.createFromFile(f) } catch (e: Exception) { }
            return Typeface.DEFAULT
        }
        return when (s.toIntOrNull() ?: 0) {
            1 -> Typeface.SERIF
            2 -> Typeface.MONOSPACE
            3 -> Typeface.create("cursive", Typeface.NORMAL)
            else -> Typeface.DEFAULT
        }
    }

    private class K(val c: Context, val w: JSONObject, val snap: JSONObject, val W: Int, val H: Int) {
        val d = c.resources.displayMetrics.density
        val sc = w.optInt("fs", 100) / 100f
        val tf = typeface(c, w.opt("ft")?.toString())
        val nf: Typeface = run {
            val s = w.opt("nf")?.toString() ?: "0"
            if (s == "0" || s.isEmpty()) tf else if (s.startsWith("f:")) typeface(c, s) else typeface(c, ((s.toIntOrNull() ?: 1) - 1).toString())
        }
        val tc = col(w.optString("tc"), Color.WHITE)
        val nl = w.optString("nl", "font")
        val tg = w.optBoolean("tg")
        val now = System.currentTimeMillis()
        val today: String = YMD.format(Date(now))
        fun dp(v: Float) = v * d
        fun num(s: String): String {
            if (nl == "font") return s
            val ar = "٠١٢٣٤٥٦٧٨٩"
            return buildString { s.forEach { ch ->
                val v = if (ch in '0'..'9') ch - '0' else ar.indexOf(ch)
                append(if (v < 0) ch else if (nl == "ar") ar[v] else ('0' + v)) } }
        }
        fun txt(cv: Canvas, s0: String, x: Float, y: Float, size: Float, bold: Boolean = false, alpha: Int = 255,
                align: Paint.Align = Paint.Align.RIGHT, big: Boolean = false, maxW: Float = 0f) {
            val p = TextPaint(Paint.ANTI_ALIAS_FLAG)
            p.typeface = if (big) nf else tf
            p.isFakeBoldText = bold
            p.textSize = size * sc * d
            p.color = tc; p.alpha = alpha; p.textAlign = align
            var s = num(s0)
            if (maxW > 0) s = TextUtils.ellipsize(s, p, maxW, TextUtils.TruncateAt.END).toString()
            if (tg && big) { p.alpha = 40; cv.drawText(s, x, y, p); p.style = Paint.Style.STROKE; p.strokeWidth = 1.2f * d; p.alpha = 200 }
            cv.drawText(s, x, y, p)
        }
        /** نص كبير: يتقلص ليناسب العرض، أو «ممدود» ليملأه؛ ونص زجاجي (حدود فقط) عند تفعيله. */
        fun big(cv: Canvas, s0: String, cx: Float, base: Float, maxW: Float, px: Float, stretch: Boolean, digits: Boolean = false) {
            val s = num(s0)
            val p = TextPaint(Paint.ANTI_ALIAS_FLAG)
            p.typeface = if (digits) nf else tf
            p.textSize = px * sc; p.textAlign = Paint.Align.CENTER; p.color = tc
            val tw = maxOf(1f, p.measureText(s))
            val sx = if (stretch) maxW / tw else minOf(1f, maxW / tw)
            val sy = if (stretch) 1f else sx
            cv.save(); cv.translate(cx, base); cv.scale(sx, sy)
            if (tg) { p.alpha = 40; cv.drawText(s, 0f, 0f, p); p.style = Paint.Style.STROKE; p.strokeWidth = 1.4f * d / maxOf(.3f, sx); p.alpha = 200 }
            cv.drawText(s, 0f, 0f, p)
            cv.restore()
        }
        fun fill(col: Int, a: Int = 255) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col; alpha = a }
        fun stroke(col: Int, a: Int, wd: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col; alpha = a; style = Paint.Style.STROKE; strokeWidth = wd }
        fun pill(cv: Canvas, s: String, xr: Float, yc: Float) {
            val p = TextPaint(Paint.ANTI_ALIAS_FLAG); p.typeface = tf; p.textSize = 11f * sc * d
            val tw = p.measureText(num(s)); val h = dp(22f) * sc
            cv.drawRoundRect(RectF(xr - tw - dp(20f), yc - h / 2, xr, yc + h / 2), h / 2, h / 2, fill(Color.WHITE, 40))
            txt(cv, s, xr - dp(10f), yc + 4f * sc * d, 11f, false, 230)
        }
        fun hm(t: String): String {
            val p = t.split(":"); if (p.size < 2) return t
            val h = p[0].toIntOrNull() ?: return t
            return String.format(Locale.US, "%02d:%s %s", if (h % 12 == 0) 12 else h % 12, p[1], if (h < 12) "ص" else "م")
        }
        fun tasks(): List<JSONObject> {
            val a = snap.optJSONArray("tasks") ?: JSONArray()
            return (0 until a.length()).map { a.getJSONObject(it) }
        }
        fun todayTasks() = tasks().filter { it.optString("date") == today }.sortedBy { it.optString("time") }
        fun hj(fmt: String, t: Long): String = try {
            android.icu.text.SimpleDateFormat(fmt, android.icu.util.ULocale("ar@calendar=islamic-umalqura;numbers=latn")).format(Date(t))
        } catch (e: Exception) { "" }
        fun rows(cv: Canvas, list: List<JSONObject>, xr: Float, xl: Float, y0: Float, rowH: Float, max: Int) {
            var y = y0
            list.take(max).forEach { t ->
                cv.drawRoundRect(RectF(xr - dp(3f), y, xr, y + rowH * 0.82f), dp(2f), dp(2f), fill(col(t.optString("c"), 0xFF3B82F6.toInt())))
                txt(cv, t.optString("t") + (if (t.optBoolean("done")) " ✓" else ""), xr - dp(10f), y + rowH * 0.36f, 13f, true, 255, Paint.Align.RIGHT, false, xr - xl - dp(10f))
                val tm = t.optString("time"); txt(cv, if (tm.isEmpty()) "طوال اليوم" else hm(tm), xr - dp(10f), y + rowH * 0.72f, 10.5f, false, 170)
                y += rowH
            }
        }
    }

    fun draw(c: Context, w: JSONObject, snap: JSONObject, W: Int, H: Int): Bitmap {
        val k = K(c, w, snap, W, H)
        val d = k.d
        val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        val rect = RectF(0f, 0f, W.toFloat(), H.toFloat())
        val radius = min((if (w.optBoolean("blur")) 28f else w.optDouble("rad", 24.0).toFloat()) * d, min(W, H) / 2f)
        val layer = cv.saveLayer(rect, null)
        if (w.optBoolean("bg", true)) drawBg(k, cv, rect)
        drawFx(k, cv, rect, radius)
        val mask = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
        cv.drawRoundRect(rect, radius, radius, mask)
        cv.restoreToCount(layer)
        drawContent(k, cv)
        return bmp
    }

    private fun drawBg(k: K, cv: Canvas, r: RectF) {
        val w = k.w
        val a = (w.optInt("op", 100).coerceIn(0, 100) * 255 / 100)
        val img = w.optString("img")
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.alpha = a
        if (img.startsWith("data:image") && img.contains("base64,")) {
            try {
                val bytes = Base64.decode(img.substringAfter("base64,"), Base64.DEFAULT)
                val bm = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                if (bm != null) {
                    val sc = maxOf(r.width() / bm.width, r.height() / bm.height)
                    val sw = r.width() / sc; val sh = r.height() / sc
                    val sx = (bm.width - sw) / 2; val sy = (bm.height - sh) / 2
                    cv.drawBitmap(bm, Rect(sx.toInt(), sy.toInt(), (sx + sw).toInt(), (sy + sh).toInt()), r, p)
                    cv.drawRect(r, Paint().apply { color = Color.BLACK; alpha = 64 * a / 255 })
                    return
                }
            } catch (e: Exception) { }
        }
        if (w.optBoolean("pray")) {
            val h = Calendar.getInstance().let { it.get(Calendar.HOUR_OF_DAY) + it.get(Calendar.MINUTE) / 60f }
            val (c0, c1) = when {
                h >= 19.5f || h < 4.5f -> 0xFF05070F to 0xFF2B2450
                h < 6f -> 0xFF1B2A5C to 0xFFC06A4A
                h < 15.5f -> 0xFF2A7FD6 to 0xFF8FD0FF
                h < 18f -> 0xFFD9962B to 0xFFF2D28A
                else -> 0xFF8A2C4A to 0xFFF08A4B
            }
            p.shader = LinearGradient(0f, 0f, r.width() * .35f, r.height(), c0.toInt(), c1.toInt(), Shader.TileMode.CLAMP)
        } else if (w.optString("fill") == "grad") {
            p.shader = LinearGradient(0f, 0f, r.width(), r.height(), col(w.optString("c1"), Color.DKGRAY), col(w.optString("c2"), Color.BLACK), Shader.TileMode.CLAMP)
        } else p.color = col(w.optString("c1"), 0xFF14161F.toInt())
        p.alpha = a
        cv.drawRect(r, p)
    }

    private fun glass(k: K, cv: Canvas, r: RectF, radius: Float) {
        cv.drawRect(r, Paint().apply { shader = LinearGradient(0f, 0f, r.width(), r.height(), 0x42FFFFFF, 0x0DFFFFFF, Shader.TileMode.CLAMP) })
        cv.drawRoundRect(RectF(r).apply { inset(k.d, k.d) }, radius, radius, k.stroke(Color.WHITE, 95, k.d * 1.2f))
    }

    /** «تأثير سيري»: حافة متوهجة بألوان متدرجة. */
    private fun siri(k: K, cv: Canvas, r: RectF, radius: Float) {
        val d = k.d
        val cols = intArrayOf(0xFFFF4D8D.toInt(), 0xFFFF9F43.toInt(), 0xFFFFD23F.toInt(), 0xFF3DDC97.toInt(), 0xFF4DABF7.toInt(), 0xFF9B6BFF.toInt(), 0xFFFF4D8D.toInt())
        val sw = SweepGradient(r.centerX(), r.centerY(), cols, null)
        val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = sw; style = Paint.Style.STROKE; strokeWidth = 7 * d; alpha = 90; maskFilter = BlurMaskFilter(9 * d, BlurMaskFilter.Blur.NORMAL) }
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = sw; style = Paint.Style.STROKE; strokeWidth = 2.5f * d }
        val rr = RectF(r).apply { inset(1.5f * d, 1.5f * d) }
        cv.drawRoundRect(rr, radius, radius, glow); cv.drawRoundRect(rr, radius, radius, line)
    }

    /** «زجاج سائل»: لمعة منحنية وحافة مضيئة. */
    private fun liquid(k: K, cv: Canvas, r: RectF, radius: Float) {
        val d = k.d
        cv.drawRect(r, Paint().apply { shader = RadialGradient(r.width() * .2f, r.height() * .1f, r.width() * .85f, 0x61FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP) })
        cv.drawRect(r, Paint().apply { shader = LinearGradient(0f, 0f, r.width() * .5f, r.height(), 0x24FFFFFF, 0x05FFFFFF, Shader.TileMode.CLAMP) })
        val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 2 * d
            shader = LinearGradient(0f, 0f, r.width(), r.height(), intArrayOf(0xE6FFFFFF.toInt(), 0x1AFFFFFF, 0x80FFFFFF.toInt()), null, Shader.TileMode.CLAMP)
        }
        cv.drawRoundRect(RectF(r).apply { inset(d, d) }, radius, radius, rim)
    }

    private fun toMin(t: String): Int { val p = t.split(":"); return (p[0].toIntOrNull() ?: 0) * 60 + (p.getOrNull(1)?.toIntOrNull() ?: 0) }

    private fun prayRow(k: K, cv: Canvas, xl: Float, xr: Float, y0: Float, h: Float, cal: Calendar) {
        val d = k.d
        val pi = k.snap.optJSONObject("pi")
        val arr = k.snap.optJSONObject("pt")?.optJSONArray(k.today)
        if (pi == null || !pi.optBoolean("loc") || arr == null || arr.length() < 6) {
            k.txt(cv, "حدّد موقعك من الإعدادات ← أوقات الصلاة", (xl + xr) / 2, y0 + h / 2, 11f, false, 200, Paint.Align.CENTER); return
        }
        val now = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        val jum = pi.optBoolean("jum", true) && cal.get(Calendar.DAY_OF_WEEK) == Calendar.FRIDAY
        val names = arrayOf("الفجر", "الشروق", if (jum) "الجمعة" else "الظهر", "العصر", "المغرب", "العشاء")
        val idx = (0..5).filter { pi.optBoolean("sun", true) || it != 1 }
        val iq = pi.optJSONArray("iq")
        val cur = idx.lastOrNull { it != 1 && toMin(arr.getString(it)) <= now }
        var hi: Int
        val line: String
        if (pi.optBoolean("iqOn") && cur != null && iq != null && iq.optInt(cur) > 0 && now < toMin(arr.getString(cur)) + iq.optInt(cur)) {
            hi = cur
            line = "الإقامة بعد " + (toMin(arr.getString(cur)) + iq.optInt(cur) - now) + " د"
        } else {
            val nx = idx.firstOrNull { toMin(arr.getString(it)) > now }
            val df = (if (nx == null) toMin(arr.getString(idx[0])) + 1440 else toMin(arr.getString(nx))) - now
            hi = nx ?: idx[0]
            line = names[hi] + " بعد " + (df / 60) + " س " + (df % 60) + " د"
        }
        val cw = (xr - xl) / idx.size
        for ((j, i) in idx.withIndex()) {
            val cx = xr - (j + .5f) * cw
            if (i == hi) cv.drawRoundRect(RectF(cx - cw * .47f, y0, cx + cw * .47f, y0 + h * .72f), 10 * d, 10 * d, k.fill(Color.WHITE, 50))
            k.txt(cv, names[i], cx, y0 + h * .28f, 9f, false, 200, Paint.Align.CENTER)
            k.txt(cv, k.hm(arr.getString(i)), cx, y0 + h * .58f, 9.5f, true, 255, Paint.Align.CENTER)
        }
        k.txt(cv, line, (xl + xr) / 2, y0 + h * .93f, 10f, false, 210, Paint.Align.CENTER)
    }

    private fun kwEval(expr: String, now: Long): String {
        var s = Regex("\\\$df\\(([^)]*)\\)\\\$").replace(expr) { m ->
            try { SimpleDateFormat(m.groupValues[1], Locale.forLanguageTag("ar-u-nu-latn")).format(Date(now)) } catch (e: Exception) { "" }
        }
        s = Regex("\\\$[^\$]*\\\$").replace(s, "")
        return s
    }

    /** ويدجت مستورد من ملف kwgt: نصوص وأشكال بسيطة موضوعة نسبةً إلى مقاس التصميم الأصلي. */
    private fun drawKw(k: K, cv: Canvas) {
        val kw = k.w.optJSONObject("kw") ?: return
        val items = kw.optJSONArray("items") ?: return
        val kwW = kw.optDouble("W", 400.0).toFloat(); val kwH = kw.optDouble("H", 400.0).toFloat()
        val u = min(k.W / kwW, k.H / kwH)
        for (i in 0 until items.length()) {
            val o = items.getJSONObject(i)
            val x = k.W * o.optDouble("ax", .5).toFloat() + u * o.optDouble("x", 0.0).toFloat()
            val y = k.H * o.optDouble("ay", .5).toFloat() + u * o.optDouble("y", 0.0).toFloat()
            val base = col(o.optString("c"), Color.WHITE)
            val alpha = (o.optDouble("a", 1.0) * 255).toInt().coerceIn(0, 255)
            if (o.optString("k") == "t") {
                val p = TextPaint(Paint.ANTI_ALIAS_FLAG)
                val fid = o.optString("f")
                p.typeface = if (fid.isNotEmpty()) typeface(k.c, "f:$fid") else k.tf
                p.textSize = u * o.optDouble("s", 20.0).toFloat()
                p.color = base; p.alpha = alpha
                p.textAlign = when (o.optString("al")) { "L" -> Paint.Align.LEFT; "R" -> Paint.Align.RIGHT; else -> Paint.Align.CENTER }
                cv.drawText(k.num(kwEval(o.optString("tx"), k.now)), x, y + p.textSize * .35f, p)
            } else {
                val hw = u * o.optDouble("w", 100.0).toFloat() / 2; val hh = u * o.optDouble("h", 100.0).toFloat() / 2
                val p = Paint(Paint.ANTI_ALIAS_FLAG)
                p.color = base; p.alpha = alpha
                if (o.optInt("st") == 1) { p.style = Paint.Style.STROKE; p.strokeWidth = u * o.optDouble("sw", 4.0).toFloat() }
                val r = RectF(x - hw, y - hh, x + hw, y + hh)
                when (o.optString("sh")) {
                    "o" -> cv.drawOval(r, p)
                    "r" -> cv.drawRoundRect(r, min(hw, hh) * .36f, min(hw, hh) * .36f, p)
                    else -> cv.drawRect(r, p)
                }
            }
        }
    }

    private fun drawFx(k: K, cv: Canvas, r: RectF, radius: Float) {
        val w = k.w; val d = k.d
        when (w.optString("fx")) {
            "glass" -> glass(k, cv, r, radius)
            "siri" -> siri(k, cv, r, radius)
            "liquid" -> liquid(k, cv, r, radius)
            "lsiri" -> { liquid(k, cv, r, radius); siri(k, cv, r, radius) }
            "sheen" -> cv.drawRect(r, Paint().apply {
                shader = LinearGradient(0f, 0f, r.width(), r.height() * .8f, intArrayOf(0x4DFFFFFF, 0x00FFFFFF, 0x1FFFFFFF), floatArrayOf(0f, .45f, 1f), Shader.TileMode.CLAMP) })
            "dots" -> { val p = k.fill(Color.WHITE, 70); var y = 5 * d; while (y < r.height()) { var x = 5 * d; while (x < r.width()) { cv.drawCircle(x, y, d, p); x += 10 * d }; y += 10 * d } }
            "grid" -> { val p = k.stroke(Color.WHITE, 32, 1f); var x = 0f; while (x < r.width()) { cv.drawLine(x, 0f, x, r.height(), p); x += 14 * d }
                var y = 0f; while (y < r.height()) { cv.drawLine(0f, y, r.width(), y, p); y += 14 * d } }
        }
        if (w.optBoolean("glass")) {
            cv.drawRect(r, Paint().apply { shader = LinearGradient(0f, 0f, r.width(), r.height(), 0x4DFFFFFF, 0x0AFFFFFF, Shader.TileMode.CLAMP) })
            cv.drawRoundRect(RectF(r).apply { inset(d * .6f, d * .6f) }, radius, radius, k.stroke(Color.WHITE, 115, d * 1.2f))
        }
        if (w.optBoolean("pop")) {
            val po = w.optInt("popOp", 85) / 100f
            val th = w.optDouble("th", 1.2).toFloat() * d
            val eS = w.optInt("eS", 0) / 100f; val iS = w.optInt("iS", 50) / 100f
            val gw = (10 + w.optDouble("th", 1.2) * 8).toFloat() * d
            val ic = col(w.optString("iC"), Color.WHITE); val ec = col(w.optString("eC"), Color.WHITE)
            val steps = 10
            for (i in 0 until steps) {
                val f = 1f - i / steps.toFloat()
                val rr = RectF(r).apply { inset(gw / steps * i + th, gw / steps * i + th) }
                cv.drawRoundRect(rr, maxOf(0f, radius - gw / steps * i), maxOf(0f, radius - gw / steps * i), k.stroke(ic, (255 * iS * po * f * f * .5f).toInt(), gw / steps + 1f))
            }
            cv.drawRoundRect(RectF(r).apply { inset(th / 2, th / 2) }, radius, radius, k.stroke(ec, (255 * eS * po).toInt(), th))
        }
    }

    private fun drawContent(k: K, cv: Canvas) {
        val w = k.w; val d = k.d; val mg = w.optInt("mg", 5)
        val px = (10 + mg * 2) * d; val py = (6 + mg * 2) * d
        val W = k.W.toFloat(); val H = k.H.toFloat()
        val xr = W - px; val xl = px; val top = py; val cal = Calendar.getInstance()
        val T = k.todayTasks()
        val wk = AR[cal.get(Calendar.DAY_OF_WEEK) - 1]
        val dayN = cal.get(Calendar.DAY_OF_MONTH).toString()
        when (w.optString("type")) {
            "next" -> {
                val nowS = k.today + " " + String.format(Locale.US, "%02d:%02d", cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE))
                val up = k.tasks().filter { !it.optBoolean("done") && (it.optString("date") + " " + it.optString("time").ifEmpty { "00:00" }) >= nowS }
                    .minByOrNull { it.optString("date") + it.optString("time") }
                if (up == null) { k.txt(cv, "لا مواعيد قادمة", W / 2, H / 2, 14f, false, 200, Paint.Align.CENTER); return }
                val dt = YMD.parse(up.optString("date")) ?: Date()
                val dc = Calendar.getInstance().apply { time = dt }
                val bw = minOf(H * 0.9f, 64 * d)
                val box = RectF(xr - bw, (H - H * .78f) / 2, xr, (H + H * .78f) / 2)
                cv.drawRoundRect(box, 12 * d, 12 * d, k.fill(Color.WHITE, 22)); cv.drawRoundRect(box, 12 * d, 12 * d, k.stroke(Color.WHITE, 60, d))
                k.txt(cv, AR[dc.get(Calendar.DAY_OF_WEEK) - 1], box.centerX(), box.top + box.height() * .3f, 9f, false, 180, Paint.Align.CENTER)
                k.txt(cv, dc.get(Calendar.DAY_OF_MONTH).toString(), box.centerX(), box.bottom - box.height() * .15f, 22f, true, 255, Paint.Align.CENTER, true)
                val tx = box.left - 12 * d
                k.txt(cv, "الموعد القادم", tx, H * .30f, 10f, false, 170)
                k.txt(cv, up.optString("title").ifEmpty { up.optString("t") }, tx, H * .55f, 15f, true, 255, Paint.Align.RIGHT, false, tx - xl - 70 * d)
                val tm = up.optString("time"); if (tm.isNotEmpty()) k.txt(cv, k.hm(tm), tx, H * .78f, 11f, false, 170)
                val t0 = (dt.time + (up.optString("time").takeIf { it.length >= 4 }?.let { (it.substringBefore(":").toLongOrNull() ?: 0L) * 3600000L + (it.substringAfter(":").toLongOrNull() ?: 0L) * 60000L } ?: 0L))
                val mins = maxOf(0L, (t0 - k.now) / 60000)
                k.pill(cv, "بعد " + (if (mins < 60) "$mins د" else if (mins < 1440) "${mins / 60} س" else "${mins / 1440} ي"), xl + 70 * d, H / 2)
            }
            "today" -> {
                k.txt(cv, dayN, xr, top + 34 * d * k.sc, 30f, true, 255, Paint.Align.RIGHT, true)
                k.txt(cv, wk, xr - 46 * d * k.sc, top + 16 * d * k.sc, 11f, false, 190)
                k.txt(cv, MON[cal.get(Calendar.MONTH)], xr - 46 * d * k.sc, top + 31 * d * k.sc, 10f, false, 150)
                val ly = top + 44 * d * k.sc
                cv.drawLine(xl, ly, xr, ly, k.stroke(Color.WHITE, 45, d))
                if (T.isEmpty()) k.txt(cv, "لا مواعيد اليوم", W / 2, (ly + H) / 2, 13f, false, 190, Paint.Align.CENTER)
                else k.rows(cv, T, xr, xl, ly + 8 * d, 34 * d * k.sc, 2)
                if (T.size > 2) k.txt(cv, "+" + (T.size - 2) + " مواعيد أخرى", xr, H - py, 10f, false, 150)
            }
            "agenda" -> {
                val sw = W * .36f
                k.txt(cv, wk, xr, top + 14 * d, 11f, false, 190)
                k.txt(cv, dayN, xr, top + 62 * d * k.sc, 40f, true, 255, Paint.Align.RIGHT, true)
                k.txt(cv, MON[cal.get(Calendar.MONTH)] + " " + cal.get(Calendar.YEAR), xr, H * .66f, 10.5f, false, 190)
                k.txt(cv, k.hj("d MMMM y", k.now), xr, H * .78f, 9.5f, false, 150)
                k.pill(cv, T.size.toString() + " مواعيد اليوم", xr, H - py - 8 * d)
                val x2 = xr - sw
                if (T.isEmpty()) k.txt(cv, "لا مواعيد اليوم", (x2 + xl) / 2, H / 2, 13f, false, 190, Paint.Align.CENTER)
                else k.rows(cv, T, x2 - 8 * d, xl, top + 8 * d, 40 * d * k.sc, 3)
                if (T.size > 3) k.txt(cv, "+" + (T.size - 3) + " مواعيد أخرى", x2 - 8 * d, H - py, 10f, false, 150)
            }
            "month" -> {
                k.txt(cv, k.hj("MMMM y", k.now), xr, top + 14 * d * k.sc, 13f, true)
                val gy = top + 28 * d * k.sc
                val cw = (xr - xl) / 7f
                val first = Calendar.getInstance().apply { set(Calendar.DAY_OF_MONTH, 1) }.get(Calendar.DAY_OF_WEEK) - 1
                val nd = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
                val rows = (first + nd + 6) / 7
                val ch = (H - gy - py) / (rows + 1)
                for (i in 0 until 7) k.txt(cv, if (cw > 34 * d) WKF[i] else WK[i], xr - (i + .5f) * cw, gy + ch * .6f, 9f, false, 150, Paint.Align.CENTER)
                for (day in 1..nd) {
                    val idx = first + day - 1; val col = idx % 7; val row = idx / 7
                    val cx = xr - (col + .5f) * cw; val cy = gy + ch * (row + 1) + ch * .45f
                    val t = Calendar.getInstance().apply { set(Calendar.DAY_OF_MONTH, day) }.timeInMillis
                    if (day == cal.get(Calendar.DAY_OF_MONTH)) cv.drawCircle(cx, cy - ch * .1f, min(cw, ch) * .46f, k.fill(0xFF3B82F6.toInt()))
                    k.txt(cv, day.toString(), cx, cy, 10.5f, false, 255, Paint.Align.CENTER, true)
                    k.txt(cv, k.hj("d", t), cx, cy + ch * .32f, 6.5f, false, 130, Paint.Align.CENTER, true)
                }
            }
            "count" -> {
                var title = w.optString("title"); var date = w.optString("date")
                if (date.isEmpty()) {
                    val u = k.tasks().filter { !it.optBoolean("done") && it.optString("date") >= k.today }.minByOrNull { it.optString("date") }
                    if (u != null) { date = u.optString("date"); if (title.isEmpty()) title = u.optString("t") }
                }
                val days = if (date.isEmpty()) -1L else maxOf(0L, ((YMD.parse(date)?.time ?: 0L) - (YMD.parse(k.today)?.time ?: 0L)) / 86400000L)
                k.txt(cv, title.ifEmpty { "ضع عنوان" }, W / 2, top + 14 * d * k.sc, 12f, false, 200, Paint.Align.CENTER, false, W - 2 * px)
                val r = min(W, H) * .27f
                cv.drawCircle(W / 2, H / 2 + 4 * d, r, k.fill(Color.WHITE, 36))
                k.txt(cv, if (days < 0) "—" else days.toString(), W / 2, H / 2 + 4 * d + r * .34f, 30f, true, 255, Paint.Align.CENTER, true)
                k.txt(cv, "يوم متبقي", W / 2, H - py - 2 * d, 11f, false, 190, Paint.Align.CENTER)
            }
            "dual" -> {
                k.txt(cv, wk, W / 2, top + 34 * d * k.sc, 24f, true, 255, Paint.Align.CENTER)
                val bw = (W - 2 * px - 10 * d) / 2; val bt = H * .5f; val bh = H - bt - py
                val b1 = RectF(xr - bw, bt, xr, bt + bh); val b2 = RectF(xl, bt, xl + bw, bt + bh)
                for ((b, big, small) in listOf(Triple(b1, k.hj("d", k.now), k.hj("MMMM", k.now)), Triple(b2, dayN, MON[cal.get(Calendar.MONTH)]))) {
                    cv.drawRoundRect(b, 12 * d, 12 * d, k.stroke(Color.WHITE, 60, d))
                    k.txt(cv, big, b.centerX(), b.top + b.height() * .5f, 22f, true, 255, Paint.Align.CENTER, true)
                    k.txt(cv, small, b.centerX(), b.bottom - b.height() * .14f, 10f, false, 170, Paint.Align.CENTER)
                }
            }
            "note" -> {
                val n = snapNote(k)
                cv.drawRoundRect(RectF(xr - 4 * d, top, xr, top + 18 * d), 2 * d, 2 * d, k.fill(0xFF3B82F6.toInt()))
                k.txt(cv, n?.optString("t") ?: "تذكير", xr - 12 * d, top + 14 * d, 15f, true, 255, Paint.Align.RIGHT, false, xr - xl - 12 * d)
                val body = n?.optString("b") ?: "اكتب ملاحظتك من المحرر"
                val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = k.tf; textSize = (if (n != null) 13f else 17f) * k.sc * d; color = k.tc; alpha = 180 }
                val sl = android.text.StaticLayout.Builder.obtain(k.num(body), 0, k.num(body).length, tp, (xr - xl).toInt())
                    .setMaxLines(4).setEllipsize(TextUtils.TruncateAt.END).setAlignment(android.text.Layout.Alignment.ALIGN_NORMAL).build()
                cv.save(); cv.translate(xl, top + 28 * d); sl.draw(cv); cv.restore()
                k.txt(cv, wk, xr, H - py, 10f, false, 150)
            }
            "clock" -> {
                val hh = cal.get(Calendar.HOUR).let { if (it == 0) 12 else it }
                val t = String.format(Locale.US, "%02d:%02d", hh, cal.get(Calendar.MINUTE))
                k.big(cv, t, W / 2, H * .62f, W - 2 * px, if (H > W * .75f) W * .34f else H * .5f, w.optString("st") == "ext", true)
                k.txt(cv, wk + "، " + dayN + " " + MON[cal.get(Calendar.MONTH)], W / 2, H * .88f, 12f, false, 210, Paint.Align.CENTER)
            }
            "weekday", "greg", "hijri" -> {
                val st = w.optString("st", "a")
                val type = w.optString("type")
                val name = when (type) {
                    "greg" -> if (w.optString("mn") == "shami") SH[cal.get(Calendar.MONTH)] else MON[cal.get(Calendar.MONTH)]
                    "hijri" -> k.hj("MMMM", k.now)
                    else -> wk
                }
                val size = if (type == "weekday") when (st) { "b" -> .46f; "d1" -> .6f; "d2" -> .36f; "d3" -> .32f; "ext" -> .46f; else -> .38f } else .4f
                val stretch = type == "weekday" && (st == "ext" || st == "d2" || st == "d3")
                k.big(cv, name, W / 2, H * .6f, (W - 2 * px) * (if (st == "d3") .86f else 1f), H * size, stretch)
                val line = if (type == "hijri") k.hj("d MMMM y", k.now) else SimpleDateFormat("yyyy/MM/dd", Locale.US).format(Date(k.now))
                k.txt(cv, line, W / 2, H * .88f, 13f, false, 220, Paint.Align.CENTER)
            }
            "dual4" -> {
                val cy = H * .62f
                val m = cal.get(Calendar.MONTH)
                k.txt(cv, MON[m], W * .82f, cy, 18f, true, 255, Paint.Align.CENTER, false, W * .26f)
                k.txt(cv, dayN, W * .62f, cy + 2 * d, 26f, true, 255, Paint.Align.CENTER, true)
                cv.drawLine(W * .5f, H * .25f, W * .5f, H * .75f, k.stroke(Color.WHITE, 70, d))
                k.txt(cv, k.hj("d", k.now), W * .38f, cy + 2 * d, 26f, true, 255, Paint.Align.CENTER, true)
                k.txt(cv, k.hj("MMMM", k.now), W * .18f, cy, 18f, true, 255, Paint.Align.CENTER, false, W * .26f)
            }
            "triple", "triplep" -> {
                val cy = if (w.optString("type") == "triple") H * .62f else H * .36f
                val m = cal.get(Calendar.MONTH)
                k.txt(cv, MON[m], W * .83f, cy, 20f, true, 255, Paint.Align.CENTER, false, W * .3f)
                cv.drawLine(W * .66f, cy - 22 * d, W * .66f, cy + 10 * d, k.stroke(Color.WHITE, 70, d))
                k.txt(cv, wk, W * .5f, cy, 20f, true, 255, Paint.Align.CENTER, false, W * .3f)
                cv.drawLine(W * .34f, cy - 22 * d, W * .34f, cy + 10 * d, k.stroke(Color.WHITE, 70, d))
                k.txt(cv, k.hj("MMMM", k.now), W * .17f, cy, 20f, true, 255, Paint.Align.CENTER, false, W * .3f)
                if (w.optString("type") == "triplep") prayRow(k, cv, xl, xr, H * .6f, H * .36f, cal)
            }
            "prayer" -> prayRow(k, cv, xl, xr, H * .1f, H * .8f, cal)
            "dots" -> {
                val n = cal.getActualMaximum(Calendar.DAY_OF_MONTH); val d0 = cal.get(Calendar.DAY_OF_MONTH)
                k.txt(cv, MON[cal.get(Calendar.MONTH)], xr, top + 12 * d * k.sc, 12f, true)
                k.txt(cv, (d0 * 100 / n).toString() + "%", xl, top + 12 * d * k.sc, 11f, false, 190, Paint.Align.LEFT)
                val gy = top + 24 * d * k.sc; val cw = (xr - xl) / 7f; val rows = (n + 6) / 7
                val chh = (H - gy - py) / rows; val rad = min(cw, chh) * .28f
                for (i in 0 until n) {
                    val cx = xr - ((i % 7) + .5f) * cw; val cy = gy + (i / 7 + .5f) * chh
                    if (i + 1 <= d0) cv.drawCircle(cx, cy, rad, k.fill(Color.WHITE)) else cv.drawCircle(cx, cy, rad, k.stroke(Color.WHITE, 150, 1.5f * d))
                }
            }
            "occ" -> {
                val o = k.snap.optJSONObject("occ")
                k.txt(cv, "🌙 المناسبة القادمة", xr, top + 12 * d, 10f, false, 190)
                if (o != null) {
                    val days = maxOf(0L, ((YMD.parse(o.optString("at"))?.time ?: 0L) - (YMD.parse(k.today)?.time ?: 0L)) / 86400000L)
                    k.txt(cv, o.optString("n"), xr, H * .52f, 17f, true, 255, Paint.Align.RIGHT, false, xr - xl)
                    k.txt(cv, "$days يوم", xr, H - py - 6 * d, 28f, true, 255, Paint.Align.RIGHT, true)
                }
            }
            "kw" -> drawKw(k, cv)
            "hab" -> {
                val hs = snapHabits(k)
                val done = hs.count { it.optInt("d") >= it.optInt("tg", 1) }
                val pct = if (hs.isEmpty()) 0f else done * 100f / hs.size
                k.txt(cv, "عادات اليوم", W / 2, top + 14 * d * k.sc, 12f, false, 200, Paint.Align.CENTER)
                val r = min(W, H) * .24f; val cx = W / 2; val cy = H / 2 + 2 * d
                val ring = RectF(cx - r, cy - r, cx + r, cy + r)
                cv.drawArc(ring, 0f, 360f, false, k.stroke(Color.WHITE, 40, 7 * d))
                cv.drawArc(ring, -90f, pct * 3.6f, false, k.stroke(0xFF22C55E.toInt(), 255, 7 * d).apply { strokeCap = Paint.Cap.ROUND })
                k.txt(cv, pct.toInt().toString() + "%", cx, cy + 7 * d, 18f, true, 255, Paint.Align.CENTER, true)
                k.txt(cv, "$done من ${hs.size}", W / 2, H - py - 2 * d, 11f, false, 190, Paint.Align.CENTER)
            }
        }
    }

    private fun snapNote(k: K): JSONObject? = k.snap.optJSONObject("note")
    private fun snapHabits(k: K): List<JSONObject> {
        val a = k.snap.optJSONArray("habits") ?: return emptyList()
        return (0 until a.length()).map { a.getJSONObject(it) }
    }
}
