package dev.nikhil.notepad.sync

import android.app.ActivityManager
import android.app.Activity
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.MessageDigest
import java.util.Date

/** What the log says about an Android device. */
class AndroidSyncDetails(private val context: Context, private val config: SyncConfig) : SyncLog.Platform {

    override fun about(): String = listOf(
        identity(context),
        "Version code: " + tell { context.packageManager.getPackageInfo(context.packageName, 0).let { if (Build.VERSION.SDK_INT >= 28) it.longVersionCode else it.versionCode } },
        "Installed by: " + tell {
            if (Build.VERSION.SDK_INT >= 30) context.packageManager.getInstallSourceInfo(context.packageName).installingPackageName
            else @Suppress("DEPRECATION") context.packageManager.getInstallerPackageName(context.packageName)
        },
        "Device: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (${Build.VERSION.SDK_INT}), ${Build.DISPLAY}, patch ${Build.VERSION.SECURITY_PATCH}",
        "Google Play services: " + versionOf("com.google.android.gms"),
        "Google Play: " + versionOf("com.android.vending"),
        "Web client: ${config.webClientId}",
        "Server: ${config.address}",
        "Online: " + tell {
            val network = context.getSystemService(ConnectivityManager::class.java)
            network.getNetworkCapabilities(network.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        },
        "Developer option \"Don't keep activities\": " + tell { Settings.Global.getInt(context.contentResolver, Settings.Global.ALWAYS_FINISH_ACTIVITIES, 0) },
        "Process: ${Process.myPid()}",
    ).joinToString("\n")

    override suspend fun recent(): String = withContext(Dispatchers.IO) { "How the app ended before:\n${ends()}\n\nSystem log of this app:\n${systemLog()}" }

    private fun ends(): String = tell {
        if (Build.VERSION.SDK_INT < 30) return@tell "unknown before Android 11"
        context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 5).joinToString("\n") {
            "${Date(it.timestamp)}: ${endName(it.reason)}, status ${it.status}, importance ${it.importance}, ${it.description}"
        }.ifEmpty { "nothing" }
    }

    private fun endName(reason: Int) = when (reason) {
        ApplicationExitInfo.REASON_CRASH -> "crash"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "native crash"
        ApplicationExitInfo.REASON_ANR -> "did not respond"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "low memory"
        ApplicationExitInfo.REASON_SIGNALED -> "killed by a signal"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "ended by the user"
        else -> "reason $reason"
    }

    /** An app only gets its own lines, also those of Google's library inside it. */
    private fun systemLog(): String = tell {
        val process = ProcessBuilder("logcat", "-d", "-v", "time", "-t", "1500").redirectErrorStream(true).start()
        val lines = process.inputStream.bufferedReader().useLines { all -> all.filter { WANTED.containsMatchIn(it) }.map { it.take(400) }.toList() }
        lines.takeLast(120).joinToString("\n").ifEmpty { "nothing" }
    }

    private fun versionOf(name: String) = tell { context.packageManager.getPackageInfo(name, 0).versionName }

    companion object {
        private val WANTED = Regex("cred|google|gms|sign|auth|androidx|runtime|activity|oauth", RegexOption.IGNORE_CASE)

        /** Notes crashes, and the windows of the app that come and go, which include the one Google's library puts under its own. */
        fun watch(application: Application, log: SyncLog) {
            val next = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, error ->
                log.add("The app crashed on ${thread.name}", error)
                next?.uncaughtException(thread, error)
            }
            application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
                private fun note(activity: Activity, what: String) = log.add("Window ${activity.javaClass.simpleName}@${System.identityHashCode(activity).toString(16)} $what")

                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) =
                    note(activity, if (savedInstanceState == null) "created" else "created again")

                override fun onActivityStarted(activity: Activity) = Unit
                override fun onActivityResumed(activity: Activity) = note(activity, "in front")
                override fun onActivityPaused(activity: Activity) = note(activity, "covered")
                override fun onActivityStopped(activity: Activity) = note(activity, "out of sight")
                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
                override fun onActivityDestroyed(activity: Activity) = note(activity, "closed, by itself: ${activity.isFinishing}")
            })
        }

        /** What an Android client in Google Cloud needs to match. Google Play signs with other keys than the ones a build is signed with. */
        internal fun identity(context: Context): String = tell {
            val prints = signatures(context).map { signature ->
                MessageDigest.getInstance("SHA-1").digest(signature.toByteArray()).joinToString(":") { "%02X".format(it) }
            }
            val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName
            (listOf("${context.packageName} $version") + prints.distinct().map { "SHA-1 $it" }).joinToString("\n")
        }

        @Suppress("DEPRECATION")
        private fun signatures(context: Context): List<Signature> {
            val packages = context.packageManager
            // The old way names the first key of an app whose key was changed, and the new way all of them.
            val first = packages.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures.orEmpty().toList()
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return first
            val all = packages.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo ?: return first
            return first + all.signingCertificateHistory.orEmpty() + all.apkContentsSigners.orEmpty()
        }

        private fun tell(value: () -> Any?): String = try {
            value().toString()
        } catch (error: PackageManager.NameNotFoundException) {
            "not found"
        } catch (error: IOException) {
            "unknown ($error)"
        } catch (error: RuntimeException) {
            "unknown ($error)"
        }
    }
}
