package app.crate

import android.app.Application
import android.util.Log
import app.crate.core.audio.AudioEngine
import app.crate.core.bugreport.AppInfo
import app.crate.core.bugreport.CrashStore

class CrateApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashStore.install(this)
        Log.i("Crate", "Starting Crate ${AppInfo.version(this)} on ${AppInfo.device()}")
        AudioEngine.start()
    }
}
