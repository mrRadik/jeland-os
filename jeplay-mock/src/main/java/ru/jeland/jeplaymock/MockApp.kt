package ru.jeland.jeplaymock

import android.app.Application
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log

class MockApp : Application() {
    val listeners = mutableSetOf<() -> Unit>()
    private val prefs by lazy { getSharedPreferences("mock", Context.MODE_PRIVATE) }
    private val main = Handler(Looper.getMainLooper())
    var cycling = false
        private set
    var interrupted = false
        private set
    val connected get() = prefs.getBoolean("connected", true) && !interrupted
    val mapError get() = prefs.getString("error", null)
    val player by lazy { MockPlayer(this) }

    fun phone(value: Boolean) {
        main.removeCallbacksAndMessages(null)
        cycling = false
        interrupted = false
        prefs.edit().putBoolean("connected", value).apply()
        notifyState()
    }

    fun cycle() {
        if (cycling || !connected) return
        cycling = true
        notifyState()
        main.postDelayed({
            interrupted = true
            notifyState()
            main.postDelayed({
                cycling = false
                interrupted = false
                notifyState()
            }, 5000)
        }, 5000)
    }

    fun map(value: String?) {
        prefs.edit().putString("error", value).apply()
        notifyState()
    }

    fun notifyState() {
        Log.i("JePlayMock", "connected=$connected map=$mapError")
        listeners.toList().forEach { it() }
    }
}
