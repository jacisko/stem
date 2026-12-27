package sk.awantech.stem

import android.app.Application

class StemApplication : Application() {
    /** Owned here, so that a send does not depend on a screen staying open. */
    lateinit var model: AppModel
        private set

    override fun onCreate() {
        super.onCreate()
        model = AppModel(this)
    }
}
