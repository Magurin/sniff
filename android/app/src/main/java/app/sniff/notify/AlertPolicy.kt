package app.sniff.notify

import app.sniff.core.model.AlertFilter
import app.sniff.core.model.VerdictLevel

/** Whether a verdict of [level] raises an alert notification. History records every level regardless. */
fun AlertFilter.allows(level: VerdictLevel): Boolean = when (this) {
    AlertFilter.ALL -> true
    AlertFilter.RISKY_ONLY -> level == VerdictLevel.DANGER || level == VerdictLevel.CAUTION
}
