package io.github.probecat.airplanescheduler.data

import androidx.annotation.StringRes
import io.github.probecat.airplanescheduler.R

enum class Behavior(@StringRes val label: Int) {
    CONSERVATIVE(R.string.behavior_conservative),
    STRICT(R.string.behavior_strict),
}
