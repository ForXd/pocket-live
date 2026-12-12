// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import android.os.SystemClock
import android.provider.Settings
import androidx.test.platform.app.InstrumentationRegistry

/** Window focus can precede removal of Android's dim/rotation overlay. InputDispatcher
 * drops taps during this interval, including shell taps. Wait before starting the
 * gesture, keeping the actual down/up times and production control timeouts intact. */
internal fun waitForPlayerWindowTransition() {
    val instrument = InstrumentationRegistry.getInstrumentation()
    val resolver = instrument.targetContext.contentResolver
    val scale = maxOf(
        Settings.Global.getFloat(resolver, Settings.Global.WINDOW_ANIMATION_SCALE, 1f),
        Settings.Global.getFloat(resolver, Settings.Global.TRANSITION_ANIMATION_SCALE, 1f)
    )
    if (scale > 0) SystemClock.sleep((450 * scale).toLong())
    instrument.waitForIdleSync()
}
