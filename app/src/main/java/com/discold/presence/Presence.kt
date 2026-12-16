package com.discold.presence

/** Discord presence layer. Only active when the native bridge was built with the Discord Social SDK. */
object Presence {
    val available: Boolean by lazy {
        try { System.loadLibrary("discold_presence"); true } catch (_: Throwable) { false }
    }
}
