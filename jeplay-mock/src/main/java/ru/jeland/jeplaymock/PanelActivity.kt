package ru.jeland.jeplaymock

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.WindowInsets
import android.widget.*

class PanelActivity : Activity() {
    private val app get() = application as MockApp
    private val mint = 0xff64e4c5.toInt()
    private val muted = 0xffabc0d2.toInt()
    private val ink = 0xff0c1726.toInt()
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private val refresh: () -> Unit = { render() }
    private lateinit var body: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val scroll = ScrollView(this).apply {
            setBackgroundColor(ink)
            setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
        }
        val center = FrameLayout(this)
        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(26))
        }
        center.addView(body, FrameLayout.LayoutParams(minOf(dp(640), resources.displayMetrics.widthPixels), -2, Gravity.CENTER_HORIZONTAL))
        scroll.addView(center)
        setContentView(scroll)
        if (app.connected) startMusic()
    }

    private fun startMusic() = startForegroundService(Intent(this, MusicService::class.java))

    override fun onStart() {
        super.onStart()
        app.listeners.add(refresh)
        render()
    }

    override fun onStop() {
        app.listeners.remove(refresh)
        super.onStop()
    }

    private fun LinearLayout.label(value: String, size: Float, color: Int = muted) {
        addView(TextView(context).apply {
            text = value
            textSize = size
            setTextColor(color)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(4), dp(5), 0, dp(6))
        })
    }

    private fun row(block: LinearLayout.() -> Unit) {
        body.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            block()
        }, -1, -2)
    }

    private fun LinearLayout.action(value: String, active: Boolean = false, enabled: Boolean = true, click: () -> Unit) {
        addView(Button(context).apply {
            text = value
            isAllCaps = false
            textSize = 15f
            minWidth = 0
            isEnabled = enabled
            alpha = if (enabled) 1f else .45f
            setTextColor(if (active) ink else -1)
            background = GradientDrawable().apply {
                cornerRadius = dp(13).toFloat()
                setColor(if (active) mint else 0xff22364c.toInt())
            }
            setPadding(dp(4), dp(4), dp(4), dp(4))
            setOnClickListener { click() }
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
    }

    private fun openClient() {
        val intent = packageManager.getLaunchIntentForPackage(CLIENT)
        if (intent != null) startActivity(intent)
        else Toast.makeText(this, "Установите Jeland OS · JePlay Test", Toast.LENGTH_LONG).show()
    }

    private fun render() {
        body.removeAllViews()
        body.label("JePlay Mock", 30f, -1)
        body.label(if (app.connected) "●   Телефон подключён" else "○   Телефон отключён", 16f, mint)
        row {
            action(if (app.connected) "Отключить" else "Подключить") {
                app.phone(!app.connected)
                if (app.connected) startMusic()
            }
            action(if (app.cycling) "Идёт тест…" else "Разрыв через 5 с", enabled = app.connected && !app.cycling && app.mapError == null) {
                app.cycle()
                openClient()
            }
        }
        body.label("Тест разрыва откроет Jeland OS и вернёт связь через 5 с после отключения.", 13f)
        body.label("Передача карты", 19f, -1)
        row {
            action("Карта", app.mapError == null) { app.map(null) }
            action("Запрет", app.mapError == "disabled") { app.map("disabled") }
            action("Ошибка", app.mapError == "test") { app.map("test") }
        }
        body.label("Медиасессия  ·  без звука", 19f, -1)
        val player = app.player
        row {
            addView(ImageView(context).apply { setImageBitmap(player.cover) },
                LinearLayout.LayoutParams(dp(64), dp(64)).apply { setMargins(dp(4), dp(5), dp(10), dp(6)) })
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                label(player.title, 20f, -1)
                label(player.artist, 15f)
            })
        }
        row {
            action("Назад", enabled = app.connected) { player.skip(-1) }
            action(if (player.playing) "Пауза" else "Играть", enabled = app.connected) { player.play(!player.playing) }
            action("Далее", enabled = app.connected) { player.skip(1) }
        }
        body.label("После запрета или ошибки повторите подключение в Jeland OS.", 13f)
        row { action("Открыть Jeland OS · JePlay Test", true) { openClient() } }
    }
}
