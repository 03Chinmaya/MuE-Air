package com.mue.app

import android.app.Application
import android.os.Build
import android.util.Log
import com.kernelflux.traceharbor.TraceHarbor
import com.kernelflux.traceharbor.dynamicconfig.IDynamicConfig
import com.kernelflux.traceharbor.plugin.Plugin
import com.kernelflux.traceharbor.plugin.PluginListener
import com.kernelflux.traceharbor.report.Issue
import com.kernelflux.traceharbor.trace.TracePlugin
import com.kernelflux.traceharbor.trace.config.TraceConfig
import com.kernelflux.traceharbor.traffic.TrafficConfig
import com.kernelflux.traceharbor.traffic.TrafficPlugin
import com.mue.core.model.ProviderId
import com.mue.core.model.Track
import com.mue.core.player.PlayerController
import sh.measure.android.Measure
import sh.measure.android.config.MeasureConfig

/**
 * Debug-only observability initialization for Measure (OkHttp latency) and
 * TraceHarbor (jank / startup / ANR / traffic). Release builds compile against
 * the empty stub in `app/src/release/`.
 */
object DebugObservability {

    fun init(app: Application) {
        // Initialize Measure BEFORE any OkHttpClient is built (HttpClientFactory / Coil).
        Measure.init(
            app,
            MeasureConfig(enableLogging = true)
        )

        val dynamicConfig = object : IDynamicConfig {
            override fun get(key: String, defStr: String): String = defStr
            override fun get(key: String, defInt: Int): Int = defInt
            override fun get(key: String, defLong: Long): Long = defLong
            override fun get(key: String, defBool: Boolean): Boolean = defBool
            override fun get(key: String, defFloat: Float): Float = defFloat
        }

        val primaryAbi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty()
        val hasArmNativeAbi = primaryAbi.startsWith("arm")

        val tracePlugin = TracePlugin(
            TraceConfig.Builder()
                .dynamicConfig(dynamicConfig)
                .enableFPS(true)
                .enableEvilMethodTrace(true)
                .enableAnrTrace(true)
                .enableSignalAnrTrace(hasArmNativeAbi)
                .enableStartup(true)
                .enableIdleHandlerTrace(true)
                .enableTouchEventTrace(hasArmNativeAbi)
                .splashActivities("com.mue.app.MainActivity;")
                .isDebug(true)
                .isDevEnv(true)
                .build()
        )

        val builder = TraceHarbor.Builder(app)
            .pluginListener(object : PluginListener {
                override fun onInit(plugin: Plugin) {
                    Log.i("TraceHarbor", "onInit plugin=${plugin.tag}")
                }

                override fun onStart(plugin: Plugin) {
                    Log.i("TraceHarbor", "onStart plugin=${plugin.tag}")
                }

                override fun onStop(plugin: Plugin) {
                    Log.i("TraceHarbor", "onStop plugin=${plugin.tag}")
                }

                override fun onDestroy(plugin: Plugin) {
                    Log.i("TraceHarbor", "onDestroy plugin=${plugin.tag}")
                }

                override fun onReportIssue(issue: Issue) {
                    Log.i("TraceHarbor", "issue type=${issue.type} tag=${issue.tag} content=${issue.content}")
                }
            })
            .plugin(tracePlugin)

        if (hasArmNativeAbi) {
            builder.plugin(TrafficPlugin(TrafficConfig(true, true, true)))
        }

        TraceHarbor.init(builder.build())
        TraceHarbor.with().startAllPlugins()
    }

    fun seedLargeQueue(playerController: PlayerController) {
        val tracks = (1..150).map { i ->
            Track(
                id = "stress_$i",
                title = "Stress Track $i",
                artist = "Test",
                album = "Stress",
                durationMs = 180_000L,
                artworkUrl = null,
                provider = ProviderId.JIOSAAVN
            )
        }
        playerController.playQueue(tracks, startIndex = 0, source = "Debug Stress")
    }
}
