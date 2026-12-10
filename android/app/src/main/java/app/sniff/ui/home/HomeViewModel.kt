package app.sniff.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.sniff.AppContainer
import app.sniff.capture.TokenCheck
import app.sniff.core.model.SniffApi
import app.sniff.notify.VerdictNotifier
import androidx.core.app.NotificationManagerCompat

/** Discover lists and the live demo of the home screen. */
class HomeViewModel(
    api: SniffApi,
    demo: LiveDemo,
    canNotify: () -> Boolean,
) : ViewModel() {
    val discover = DiscoverFeed(api, viewModelScope)
    val demo = LiveDemoController(demo, viewModelScope, risky = { discover.awaitRiskyNewToken() }, canNotify = canNotify)

    init {
        discover.start()
    }

    companion object {
        fun create(container: AppContainer, ownPackage: String, notifications: NotificationManagerCompat): HomeViewModel {
            val demo = LiveDemo(
                ownPackage = ownPackage,
                check = TokenCheck(container.verdicts, container.history),
                alert = { verdict ->
                    // A demo repeated for the same token must alert again, not update silently.
                    notifications.cancel(VerdictNotifier.notificationId(verdict.mint))
                    container.notifier.show(verdict, sourceLabel = LiveDemo.SOURCE_LABEL)
                },
            )
            return HomeViewModel(container.api, demo, canNotify = { container.notifier.canNotify() })
        }
    }
}
