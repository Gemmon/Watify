package app.watify

import android.app.Application
import app.watify.core.server.ServerData
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader

class WatifyApp : Application(), SingletonImageLoader.Factory {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        // Before the container: its stores must not read what another API's build left behind.
        ServerData.forgetIfServerChanged(filesDir, BuildConfig.API_BASE_URL)
        container = AppContainer(this)
        container.start()
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader = container.createImageLoader(context)
}
