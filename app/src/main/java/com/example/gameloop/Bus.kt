package com.example.gameloop

import android.text.format.DateFormat

object Bus {
    private const val MAX = 400
    private val lines = ArrayList<String>()
    private var listener: ((String) -> Unit)? = null

    @Synchronized
    fun log(msg: String) {
        val stamp = DateFormat.format("HH:mm:ss", System.currentTimeMillis()).toString()
        val line = "[$stamp] $msg"
        lines.add(line)
        while (lines.size > MAX) lines.removeAt(0)
        android.util.Log.i("GameLoop", line)
        listener?.invoke(line)
    }

    @Synchronized
    fun dump(): String = lines.joinToString("\n")

    @Synchronized
    fun clear() {
        lines.clear()
        listener?.invoke("")
    }

    @Synchronized
    fun setListener(l: ((String) -> Unit)?) {
        listener = l
    }
}
