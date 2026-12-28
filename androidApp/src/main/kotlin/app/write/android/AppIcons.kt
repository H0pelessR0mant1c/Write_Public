package app.write.android

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * Alternative app icons. Each icon is a launcher entry (an activity alias of [WriteActivity]); choosing one in Settings
 * only records the choice, and the swap happens here the next time Write starts, before its window appears, never
 * while it's open (switching on the spot makes launchers refresh and can leave the app hard to find).
 *
 * Exactly one entry is ever on: the new one is switched on before the old one is switched off, both without restarting
 * the app, at most once per start. If anything fails, or the chosen entry doesn't exist, the standard icon is put back.
 */
object AppIcons {
    val all = listOf("parchment" to ".MainActivity", "midnight" to ".IconMidnight", "gold" to ".IconGold", "burgundy" to ".IconBurgundy", "ink" to ".IconInk", "you" to ".IconYou",
        // 1.6.10: square, full-bleed pictures of the same icons (the wallpaper one needs the adaptive icon).
        "parchment-square" to ".IconParchmentSquare", "midnight-square" to ".IconMidnightSquare", "gold-square" to ".IconGoldSquare",
        "burgundy-square" to ".IconBurgundySquare", "ink-square" to ".IconInkSquare")

    /** The launcher entry for an icon in a shape ("adaptive" or "square"). */
    fun key(icon: String, shape: String) = if (shape == "square" && icon != "you") "$icon-square" else icon
    @Volatile private var done = false

    fun apply(ctx: Context, chosen: String) {
        if (done) return
        done = true
        val pm = ctx.packageManager
        fun cn(alias: String) = ComponentName(ctx.packageName, "app.write.android" + alias)
        val want = all.firstOrNull { it.first == chosen }?.second ?: ".MainActivity"
        fun isOn(alias: String) = when (pm.getComponentEnabledSetting(cn(alias))) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> alias == ".MainActivity"
            else -> false
        }
        try {
            if (isOn(want) && all.none { it.second != want && isOn(it.second) }) return
            pm.setComponentEnabledSetting(cn(want), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
            for ((_, alias) in all) if (alias != want && isOn(alias))
                pm.setComponentEnabledSetting(cn(alias), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
        } catch (_: Exception) {
            runCatching {
                pm.setComponentEnabledSetting(cn(".MainActivity"), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
                for ((_, alias) in all) if (alias != ".MainActivity")
                    pm.setComponentEnabledSetting(cn(alias), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
            }
        }
    }
}
