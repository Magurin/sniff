package app.sniff.ui.settings

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.sniff.BuildConfig
import app.sniff.capture.SniffNotificationListener

/** Notification listener access and POST_NOTIFICATIONS, re-read whenever the screen resumes. */
class AccessState(
    val listenerEnabled: Boolean,
    val canPostNotifications: Boolean,
    val openListenerSettings: () -> Unit,
    val requestPostNotifications: () -> Unit,
)

object SystemAccess {
    fun listenerEnabled(context: Context): Boolean =
        NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

    fun canPostNotifications(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }

    /** Straight to Sniff's switch where the OS allows it, else the listener list. */
    fun listenerSettingsIntent(context: Context): Intent {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val detail = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(
                    Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                    ComponentName(context, SniffNotificationListener::class.java).flattenToString(),
                )
            if (detail.resolveActivity(context.packageManager) != null) return detail
        }
        return Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
    }

    fun appNotificationSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
}

@Composable
fun rememberAccessState(): AccessState {
    val context = LocalContext.current
    var listener by remember { mutableStateOf(SystemAccess.listenerEnabled(context)) }
    var post by remember { mutableStateOf(SystemAccess.canPostNotifications(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        listener = SystemAccess.listenerEnabled(context)
        post = SystemAccess.canPostNotifications(context)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        post = granted || SystemAccess.canPostNotifications(context)
        if (!granted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Denied twice: Android stops showing the prompt; send the user to the app's settings.
            runCatching { context.startActivity(SystemAccess.appNotificationSettingsIntent(context).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }
    return AccessState(
        listenerEnabled = listener,
        canPostNotifications = post,
        openListenerSettings = {
            runCatching { context.startActivity(SystemAccess.listenerSettingsIntent(context).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        },
        requestPostNotifications = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                runCatching { context.startActivity(SystemAccess.appNotificationSettingsIntent(context).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
        },
    )
}

/** Chat apps Sniff knows how to name; the allow-list itself lives in [app.sniff.core.model.Settings]. */
object KnownApps {
    private val names = linkedMapOf(
        "org.telegram.messenger" to "Telegram",
        "org.telegram.messenger.web" to "Telegram (direct)",
        "org.thunderdog.challegram" to "Telegram X",
        "com.twitter.android" to "X",
        "com.discord" to "Discord",
        "com.whatsapp" to "WhatsApp",
        "org.thoughtcrime.securesms" to "Signal",
        "com.android.chrome" to "Chrome",
        "org.mozilla.firefox" to "Firefox",
        "com.brave.browser" to "Brave",
        "com.opera.browser" to "Opera",
        "com.microsoft.emmx" to "Edge",
        "com.sec.android.app.sbrowser" to "Samsung Internet",
    )

    /** `adb shell cmd notification post` posts as the shell; offered only in debug builds for testing. */
    const val ADB_SHELL = "com.android.shell"

    fun label(pkg: String): String = names[pkg] ?: if (pkg == ADB_SHELL) "ADB shell" else pkg

    /** Known name, else the installed app's label (when visible to Sniff), else the package name. */
    fun label(context: Context, pkg: String): String {
        names[pkg]?.let { return it }
        if (pkg == ADB_SHELL) return "ADB shell"
        return try {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString().ifBlank { pkg }
        } catch (e: PackageManager.NameNotFoundException) {
            pkg
        }
    }

    /** One line for the folded app list: "12 of 13 apps on", "All 13 apps on", "No apps on". */
    fun summary(on: Int, total: Int): String = when {
        on <= 0 -> "No apps on"
        on >= total -> "All $total apps on"
        else -> "$on of $total apps on"
    }

    /** Known apps plus any extra packages already allowed. */
    fun listed(allowed: Set<String>): List<String> =
        (names.keys + (if (BuildConfig.DEBUG) listOf(ADB_SHELL) else emptyList()) + allowed).distinct()
}
