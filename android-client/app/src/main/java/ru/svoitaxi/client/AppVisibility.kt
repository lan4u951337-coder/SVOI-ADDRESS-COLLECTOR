package ru.svoitaxi.client

import java.lang.ref.WeakReference

object AppVisibility {
    @Volatile private var current: WeakReference<MainActivity>? = null

    fun set(activity: MainActivity) {
        current = WeakReference(activity)
    }

    fun clear(activity: MainActivity) {
        if (current?.get() === activity) current = null
    }

    fun activity(): MainActivity? = current?.get()
}
