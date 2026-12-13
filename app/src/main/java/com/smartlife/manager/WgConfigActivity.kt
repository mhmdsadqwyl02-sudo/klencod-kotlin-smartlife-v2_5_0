package com.smartlife.manager

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

/** تظهر عند إضافة ويدجت إلى الشاشة الرئيسية (وعند «الضبط» من قائمة الويدجت): اختيار أي ويدجت من تطبيقك يُعرض. */
class WgConfigActivity : AppCompatActivity() {
    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        setResult(Activity.RESULT_CANCELED)
        val id = intent?.extras?.getInt(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) { finish(); return }
        // إضافة من زر «إضافة إلى الشاشة الرئيسية» في التطبيق: ربط تلقائي دون عرض أي شاشة
        val pin = WidgetStore.takePendingPin(this)
        if (pin != null) {
            val wl0 = WidgetStore.snap(this).optJSONArray("wg")
            var ok = false
            if (wl0 != null) for (i in 0 until wl0.length()) if (wl0.getJSONObject(i).optString("id") == pin) ok = true
            if (ok) {
                WidgetStore.setMap(this, id, pin)
                WidgetRenderer.update(this, AppWidgetManager.getInstance(this), id)
                WidgetRenderer.scheduleTick(this)
                setResult(Activity.RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
                finish(); return
            }
        }
        val d = resources.displayMetrics.density
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding((20 * d).toInt(), (28 * d).toInt(), (20 * d).toInt(), (20 * d).toInt())
            setBackgroundColor(0xFF07060A.toInt()); layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        fun label(t: String, sz: Float) = TextView(this).apply { text = t; textSize = sz; setTextColor(Color.WHITE); gravity = Gravity.START; setPadding(0, 0, 0, (10 * d).toInt()) }
        root.addView(label("اختر الويدجت", 22f))
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val wl = WidgetStore.snap(this).optJSONArray("wg")
        if (wl == null || wl.length() == 0) {
            list.addView(label("افتح التطبيق مرة واحدة أولاً ليُنشئ الويدجت، ثم أعد المحاولة.", 15f))
        } else for (i in 0 until wl.length()) {
            val w = wl.getJSONObject(i)
            list.addView(Button(this).apply {
                text = w.optString("nm") + "   (" + w.optString("size").replace('x', '×') + ")"
                setOnClickListener {
                    WidgetStore.setMap(this@WgConfigActivity, id, w.optString("id"))
                    WidgetRenderer.update(this@WgConfigActivity, AppWidgetManager.getInstance(this@WgConfigActivity), id)
                    WidgetRenderer.scheduleTick(this@WgConfigActivity)
                    setResult(Activity.RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
                    finish()
                }
            })
        }
        root.addView(ScrollView(this).apply { addView(list) }, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(Button(this).apply {
            text = "⚙ ضبط الويدجت في التطبيق"
            setOnClickListener { startActivity(Intent(this@WgConfigActivity, MainActivity::class.java).putExtra("page", "wg").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); finish() }
        })
        setContentView(root)
    }
}
