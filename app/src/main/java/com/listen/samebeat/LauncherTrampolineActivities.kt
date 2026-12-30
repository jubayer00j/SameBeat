package com.listen.samebeat

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import com.listen.samebeat.data.model.AppIconStyle

/**
 * Tiny zero-layout launcher trampoline that gives each optional app icon its own
 * matching OS cold-start static splash screen on both Android 8.1+ (windowBackground)
 * and Android 12+ (windowSplashScreenAnimatedIcon / windowSplashScreenBackground).
 */
abstract class BaseLauncherTrampolineActivity(
    private val iconStyle: AppIconStyle
) : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val forwardIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            intent?.data?.let { data ->
                action = intent?.action ?: Intent.ACTION_VIEW
                setDataAndType(data, intent?.type)
            }
            intent?.extras?.let { putExtras(it) }
            putExtra(MainActivity.EXTRA_LAUNCH_ICON_STYLE, iconStyle.id)
        }

        startActivity(forwardIntent)
        disableTransition()
        finish()
    }

    private fun disableTransition() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }
}

class MinimalLauncherActivity : BaseLauncherTrampolineActivity(AppIconStyle.MINIMAL_PRO)

class LiquidGlassLauncherActivity : BaseLauncherTrampolineActivity(AppIconStyle.LIQUID_GLASS)

class MidnightAuroraLauncherActivity : BaseLauncherTrampolineActivity(AppIconStyle.MIDNIGHT_AURORA)
