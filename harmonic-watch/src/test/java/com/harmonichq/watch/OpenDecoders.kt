package com.harmonichq.watch

import android.media.MediaCodec
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowMediaCodec

/** Counts the decoders that are open. */
@Implements(MediaCodec::class)
class OpenDecoders : ShadowMediaCodec() {
    @Implementation
    override fun native_start() {
        super.native_start()
        count++
    }

    @Implementation
    fun native_release() {
        count--
    }

    companion object {
        var count = 0
    }
}
