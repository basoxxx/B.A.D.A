package app.bada.rapstudio

import android.app.Application

class RapApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Studio.init(this)
    }
}
