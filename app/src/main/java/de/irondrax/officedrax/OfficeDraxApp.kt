package de.irondrax.officedrax

import android.app.Application

class OfficeDraxApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Design.applyNightMode(Prefs(this))
    }
}
