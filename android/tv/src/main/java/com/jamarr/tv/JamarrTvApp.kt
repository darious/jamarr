package com.jamarr.tv

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.allowHardware
import coil3.request.bitmapConfig
import android.graphics.Bitmap

class JamarrTvApp : Application(), SingletonImageLoader.Factory {
    lateinit var container: TvContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = TvContainer(this)
        container.start()
    }

    // Software RGB_565 bitmaps: on the BRAVIA, hardware bitmaps stalled the render thread on uploads, and 16-bit
    // pictures are half the bytes to decode, upload and draw (album art is opaque JPEG/PNG). PipeShack's measurements.
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context).allowHardware(false).bitmapConfig(Bitmap.Config.RGB_565).build()
}
