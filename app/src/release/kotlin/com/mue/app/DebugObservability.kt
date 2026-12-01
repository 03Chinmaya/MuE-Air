package com.mue.app

import android.app.Application

/** Release no-op stub so TraceHarbor and Measure are excluded from release APKs. */
object DebugObservability {
    fun init(app: Application) {
        // Intentional no-op in release builds.
    }
}
