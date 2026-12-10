package com.newyear.snow

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView

class MainActivity : Activity() {
    private var status: TextView? = null

    private fun prefs() = getSharedPreferences("snow", MODE_PRIVATE)

    override fun onResume() {
        super.onResume()
        status?.text = "Лаунчер: ${SnowService.launcherList}\nВерхнее окно: ${SnowService.lastTop}\nСтраница: ${SnowService.lastPage}\nИконки:\n${SnowService.lastLabels}"
    }

    private fun sw(title: String, key: String, def: Boolean, onChange: () -> Unit): Switch {
        val s = Switch(this)
        s.text = title
        s.textSize = 16f
        s.isChecked = prefs().getBoolean(key, def)
        s.setOnCheckedChangeListener { _, on ->
            prefs().edit().putBoolean(key, on).apply()
            onChange()
        }
        return s
    }

    private fun seek(title: String, key: String, def: Int): LinearLayout {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        val label = TextView(this)
        label.text = title
        label.textSize = 14f
        box.addView(label)
        val bar = SeekBar(this)
        bar.max = 100
        bar.progress = prefs().getInt(key, def)
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                prefs().edit().putInt(key, p).apply()
                SnowService.instance?.applySettings()
            }

            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        box.addView(bar)
        return box
    }

    private fun stepper(title: String, key: String, def: Int, min: Int, max: Int): LinearLayout {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        val label = TextView(this)
        label.textSize = 15f
        fun show() {
            label.text = "$title: ${prefs().getInt(key, def)}"
        }
        fun change(delta: Int) {
            val v = (prefs().getInt(key, def) + delta).coerceIn(min, max)
            prefs().edit().putInt(key, v).apply()
            show()
            SnowService.instance?.applySettings()
        }
        show()
        val minus = Button(this)
        minus.text = "−"
        minus.setOnClickListener { change(-1) }
        val plus = Button(this)
        plus.text = "+"
        plus.setOnClickListener { change(1) }
        row.addView(label, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(minus)
        row.addView(plus)
        return row
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val d = resources.displayMetrics.density
        val pad = (20 * d).toInt()

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(pad, pad * 2, pad, pad)

        val title = TextView(this)
        title.text = "🎄 Новогодний снег"
        title.textSize = 26f
        title.gravity = Gravity.CENTER_HORIZONTAL
        col.addView(title)

        col.addView(sw("Показывать снег", "enabled", true) {
            SnowService.instance?.updateVisibility()
        })
        col.addView(sw("Сугроб закрывает всё снизу (док)", "cover_dock", true) {
            SnowService.instance?.applySettings()
        })
        col.addView(sw("Ёлка с подарками", "tree_on", true) {
            SnowService.instance?.applySettings()
        })
        col.addView(stepper("Главная страница (по счёту точек)", "home_page", 2, 1, 12))
        col.addView(seek("Ёлка: слева ← → справа", "tree_x", 100))
        col.addView(seek("Ёлка: сверху ← → снизу", "tree_y", 100))

        val help = TextView(this)
        help.text = "\nДвигай ползунки, ёлка сразу переезжает (она видна поверх этого экрана и на рабочем столе).\n\n" +
            "Как включить:\n" +
            "1. Нажми «Открыть спец. возможности» и включи «Новогодний снег».\n" +
            "2. Если пункт серый (Android 13+): «Информация о приложении» → ⋮ вверху справа → «Разрешить ограниченные настройки», потом снова шаг 1.\n\n" +
            "Быстро включать и выключать снег можно плиткой «Снег» в шторке уведомлений: потяни шторку, нажми ✏️ и перетащи плитку «Снег».\n"
        help.textSize = 15f
        col.addView(help)

        val st = TextView(this)
        st.textSize = 12f
        status = st
        col.addView(st)

        val b0 = Button(this)
        b0.text = "Выключить сервис полностью"
        b0.setOnClickListener { SnowService.instance?.disableSelf() }
        col.addView(b0)

        val b1 = Button(this)
        b1.text = "Открыть спец. возможности"
        b1.setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        col.addView(b1)

        val b2 = Button(this)
        b2.text = "Информация о приложении"
        b2.setOnClickListener {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
            )
        }
        col.addView(b2)

        val sv = ScrollView(this)
        sv.addView(col)
        setContentView(sv)
    }
}
