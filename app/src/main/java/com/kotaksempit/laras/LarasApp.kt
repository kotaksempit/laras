package com.kotaksempit.laras

import android.app.Application

class LarasApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Watch.init(this)
    }
}
