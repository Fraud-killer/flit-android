package com.agentflit.sdk

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Debug
import android.provider.Settings
import java.io.File
import java.util.Locale
import java.util.TimeZone
import kotlin.math.max
import kotlin.math.min

/** What the SDK asks the phone. An interface so tests can answer for it. */
internal interface Device {
    val osVersion: String
    val model: String
    val manufacturer: String
    val androidId: String?
    val app: Map<String, String>?
    val languages: List<String>
    val timeZoneId: String
    val utcOffsetMinutes: Int
    val cpuCount: Int
    val memoryMegabytes: Int
    val screen: Map<String, Double>?
    val integrity: Map<String, Boolean>
}

internal class AndroidDevice(private val context: Context) : Device {
    override val osVersion: String get() = Build.VERSION.RELEASE ?: "unknown"
    override val model: String get() = Build.MODEL ?: "unknown"
    override val manufacturer: String get() = Build.MANUFACTURER ?: "unknown"

    /**
     * Since Android 8 this differs for every app-signing key on the device,
     * and it is hashed before it is sent in any case.
     */
    override val androidId: String?
        get() = try {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        } catch (_: Exception) {
            null
        }

    override val app: Map<String, String>?
        get() = try {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            val build = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else {
                @Suppress("DEPRECATION") info.versionCode.toLong()
            }
            buildMap {
                put("id", context.packageName)
                info.versionName?.let { put("version", it.take(32)) }
                put("build", build.toString())
            }
        } catch (_: Exception) {
            mapOf("id" to context.packageName)
        }

    override val languages: List<String>
        get() {
            val configuration = context.resources.configuration
            if (Build.VERSION.SDK_INT >= 24) {
                val locales = configuration.locales
                return (0 until locales.size()).map { locales[it].toLanguageTag() }
            }
            @Suppress("DEPRECATION")
            return listOf(configuration.locale?.toLanguageTag() ?: Locale.getDefault().toLanguageTag())
        }

    override val timeZoneId: String get() = TimeZone.getDefault().id
    override val utcOffsetMinutes: Int get() = TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000
    override val cpuCount: Int get() = Runtime.getRuntime().availableProcessors()

    override val memoryMegabytes: Int
        get() = try {
            val info = ActivityManager.MemoryInfo()
            (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(info)
            (info.totalMem / 1_048_576L).toInt()
        } catch (_: Exception) {
            0
        }

    override val screen: Map<String, Double>?
        get() = try {
            val metrics = context.resources.displayMetrics
            mapOf(
                "width" to min(metrics.widthPixels, metrics.heightPixels).toDouble(),
                "height" to max(metrics.widthPixels, metrics.heightPixels).toDouble(),
                "pixel_ratio" to metrics.density.toDouble(),
            )
        } catch (_: Exception) {
            null
        }

    /**
     * What the SDK noticed about the device. Each is the app's own
     * observation: a signal for FLIT to weigh, not proof. A modified app can
     * report whatever it likes, and a careful attacker hides all of it.
     */
    override val integrity: Map<String, Boolean>
        get() = mapOf(
            "jailbroken" to Integrity.rooted(),
            "emulator" to Integrity.emulator(),
            "debugger" to Integrity.debuggerAttached(),
            "hooking" to Integrity.hookingFrameworkLoaded(),
            "cloned_app" to Integrity.runningAsAClone(context),
        )
}

internal object Integrity {
    /** A `su` binary, a root manager, or a system image signed with test keys. */
    fun rooted(): Boolean {
        if (Build.TAGS?.contains("test-keys") == true) return true
        val traces = listOf(
            "/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su", "/system/app/Superuser.apk",
            "/data/adb/magisk", "/sbin/.magisk", "/data/adb/ksu", "/system/bin/.ext/.su",
        )
        return traces.any { exists(it) }
    }

    fun emulator(): Boolean {
        val fingerprint = Build.FINGERPRINT.orEmpty()
        val hardware = Build.HARDWARE.orEmpty()
        val product = Build.PRODUCT.orEmpty()
        return fingerprint.startsWith("generic") || fingerprint.contains("emulator") ||
            hardware == "goldfish" || hardware == "ranchu" ||
            product.startsWith("sdk_") || product.contains("emulator") || product.contains("simulator") ||
            Build.MODEL.orEmpty().contains("Emulator") || Build.MANUFACTURER.orEmpty().contains("Genymotion")
    }

    fun debuggerAttached(): Boolean = try {
        Debug.isDebuggerConnected() || Debug.waitingForDebugger()
    } catch (_: Exception) {
        false
    }

    /** An instrumentation library mapped into this process, or Xposed's bridge on the class path. */
    fun hookingFrameworkLoaded(): Boolean {
        val known = listOf("frida", "xposed", "lsposed", "substrate", "edxposed")
        val mapped = try {
            File("/proc/self/maps").useLines { lines ->
                lines.any { line -> known.any { line.lowercase(Locale.ROOT).contains(it) } }
            }
        } catch (_: Exception) {
            false
        }
        if (mapped) return true
        return try {
            Class.forName("de.robv.android.xposed.XposedBridge")
            true
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Whether the app is running inside another app's sandbox. An app's data
     * lives at /data/user/<n>/<package> (or /data/data/<package>); a cloner
     * runs it from inside its own directory instead. A work profile is a
     * different <n>, not a clone.
     */
    fun runningAsAClone(context: Context): Boolean = try {
        val path = context.applicationInfo.dataDir.orEmpty()
        val own = Regex("^/data/(?:data|user(?:_de)?/\\d+)/" + Regex.escape(context.packageName) + "/?$")
        path.isNotEmpty() && !own.matches(path)
    } catch (_: Exception) {
        false
    }

    private fun exists(path: String): Boolean = try {
        File(path).exists()
    } catch (_: Exception) {
        false
    }
}
