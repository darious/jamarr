package com.jamarr.tv

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.allowHardware

class JamarrTvApp : Application(), SingletonImageLoader.Factory {
    lateinit var container: TvContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = TvContainer(this)
        container.start()
    }

    // Software bitmaps: on the BRAVIA, hardware bitmaps stalled the render thread on uploads (PipeShack, PLAN §6).
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context).allowHardware(false).build()
}
