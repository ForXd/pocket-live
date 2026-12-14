// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.PI
import kotlin.math.sin

/** Change only the page layer's transform while the first grid is revealed. */
internal fun Modifier.waveRefraction(progress: () -> Float) = graphicsLayer {
    val reveal = progress()
    val pull = sin(reveal * PI).toFloat()
    transformOrigin = TransformOrigin(.58f, waveFrontY(.58f, reveal))
    scaleX = 1f + .006f * pull
    scaleY = 1f + .025f * pull
}
