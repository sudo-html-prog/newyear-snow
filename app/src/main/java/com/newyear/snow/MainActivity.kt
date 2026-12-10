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
import android.widget.Switch
import android.widget.TextView

class MainActivity : Activity() {
    private var status: TextView? = null

    override fun onResume() {
        super.onResume()
        status?.text = "Лаунчер: ${SnowService.launcherList}\nВерхнее окно: ${SnowService.lastTop}\nИконки:\n${SnowService.lastLabels}"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val d = resources.displayMetrics.density
        val pad = (20 * d).toInt()

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad)
        }

        col.addView(TextView(this).apply {
            text = "🎄 Новогодний снег"
            textSize = 26f
            gravity = Gravity.CENTER_HORIZONTAL
        })
        col.addView(TextView(this).apply {
            text = "\n1. Нажми кнопку ниже и включи «Новогодний снег» в специальных возможностях.\n\n" +
                "2. Если пункт серый (Android 13+): открой «Информация о приложении» → ⋮ вверху справа → «Разрешить ограниченные настройки». Потом снова шаг 1.\n\n" +
                "3. Вернись на рабочий стол: идёт снег, на иконках растут сугробы, в правом верхнем углу стоит ёлка.\n\n" +
                "Быстрый свайп между экранами сметает сугробы, медленный стряхивает с них снежинки.\n\n" +
                "Быстро включать и выключать снег можно плиткой «Снег» в шторке уведомлений: потяни шторку, нажми ✏️ и перетащи плитку «Снег».\n"
            textSize = 16f
        })
        status = TextView(this).apply { textSize = 12f }
        col.addView(status)
        col.addView(Switch(this).apply {
            text = "Показывать снег"
            textSize = 16f
            isChecked = SnowService.snowOn(this@MainActivity)
            setOnCheckedChangeListener { _, on ->
                this@MainActivity.getSharedPreferences("snow", MODE_PRIVATE)
                    .edit().putBoolean("enabled", on).apply()
                SnowService.instance?.updateVisibility()
            }
        })
        col.addView(Button(this).apply {
            text = "Выключить сервис полностью"
            setOnClickListener { SnowService.instance?.disableSelf() }
        })
        col.addView(Button(this).apply {
            text = "Открыть спец. возможности"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        })
        col.addView(Button(this).apply {
            text = "Информация о приложении"
            setOnClickListener {
                startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                )
            }
        })
        setContentView(ScrollView(this).apply { addView(col) })
    }
}
