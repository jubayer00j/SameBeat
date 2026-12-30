package com.listen.samebeat

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.listen.samebeat.data.model.AppIconStyle

/**
 * Switches between SameBeat's 3 optional launcher trampoline activities without
 * killing playback (`PackageManager.DONT_KILL_APP`).
 *
 * Always enables the target launcher component BEFORE disabling the others so the
 * app never temporarily ends up with zero enabled launcher icons.
 */
object AppIconManager {

    fun getEnabledStyle(context: Context): AppIconStyle {
        val pm = context.applicationContext.packageManager
        var defaultEnabled: AppIconStyle? = null

        for (style in AppIconStyle.entries) {
            val component = ComponentName(context.applicationContext, style.launcherActivityClassName)
            when (pm.getComponentEnabledSetting(component)) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> return style
                PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> {
                    // Only MinimalLauncherActivity has android:enabled="true" in AndroidManifest.xml
                    if (style == AppIconStyle.MINIMAL_PRO) {
                        defaultEnabled = style
                    }
                }
            }
        }
        return defaultEnabled ?: AppIconStyle.MINIMAL_PRO
    }

    fun applyIcon(context: Context, target: AppIconStyle): Boolean {
        val appContext = context.applicationContext
        val pm = appContext.packageManager
        return runCatching {
            val targetComponent = ComponentName(appContext, target.launcherActivityClassName)
            val targetState = pm.getComponentEnabledSetting(targetComponent)
            val targetAlreadyEffective =
                targetState == PackageManager.COMPONENT_ENABLED_STATE_ENABLED ||
                    (targetState == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && target == AppIconStyle.MINIMAL_PRO)

            // 1. Enable target first so the app icon can never disappear mid-switch.
            if (!targetAlreadyEffective) {
                pm.setComponentEnabledSetting(
                    targetComponent,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP
                )
            }

            // 2. Disable the other launcher components only if currently active/default-enabled.
            for (style in AppIconStyle.entries) {
                if (style == target) continue
                val otherComponent = ComponentName(appContext, style.launcherActivityClassName)
                val otherState = pm.getComponentEnabledSetting(otherComponent)
                val otherAlreadyDisabled =
                    otherState == PackageManager.COMPONENT_ENABLED_STATE_DISABLED ||
                        (otherState == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && style != AppIconStyle.MINIMAL_PRO)
                if (!otherAlreadyDisabled) {
                    pm.setComponentEnabledSetting(
                        otherComponent,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP
                    )
                }
            }
            true
        }.getOrElse { false }
    }
}
