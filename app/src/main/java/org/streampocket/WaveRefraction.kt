// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.scale
import kotlin.math.PI
import kotlin.math.sin

/** Pull the live page towards the moving lens, then settle it back into its layout. */
internal fun Modifier.waveRefraction(progress: () -> Float) = drawWithContent {
    val reveal = progress()
    if (reveal <= 0f || reveal >= 1f) {
        drawContent()
    } else {
        val pull = sin(reveal * PI).toFloat()
        val pivot = Offset(size.width * .58f, size.height * waveFrontY(.58f, reveal))
        scale(1f + .006f * pull, 1f + .025f * pull, pivot) {
            this@drawWithContent.drawContent()
        }
    }
}
