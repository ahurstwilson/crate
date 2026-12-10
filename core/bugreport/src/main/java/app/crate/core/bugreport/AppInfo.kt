package app.crate.core.bugreport

import android.content.Context
import android.os.Build

object AppInfo {
    fun version(context: Context): String {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        return "${info.versionName} (build ${info.longVersionCode})"
    }

    fun device(): String = "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})"
}
