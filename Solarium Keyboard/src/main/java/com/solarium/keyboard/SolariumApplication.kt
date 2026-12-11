package com.solarium.keyboard

import android.app.Application

/**
 * Application entry point ensuring EmojiCompat (bundled emoji2 1.7.0 with replaceAll and
 * API 35+ updatable-font support) is configured before the IME service or settings activity starts.
 */
class SolariumApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        EmojiCompatSupport.ensureInit(this)
    }
}
