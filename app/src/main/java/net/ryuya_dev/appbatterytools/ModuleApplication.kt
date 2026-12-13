package net.ryuya_dev.appbatterytools

import android.app.Application
import com.google.android.material.color.DynamicColors

class ModuleApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        DynamicColors.applyToActivitiesIfAvailable(this)
        ConfigurationAccess.grant(this)
        FrameworkServiceConnection.register(this)
    }
}
