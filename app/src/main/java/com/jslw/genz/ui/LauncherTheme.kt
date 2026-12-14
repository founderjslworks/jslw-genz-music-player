/*
 * Copyright (c) 2026 JSL WORKS PVT LTD. All rights reserved.
 * Product of JSL WORKS PVT LTD — www.jslworks.in
 * Proprietary and Confidential. Unauthorized copying or distribution is strictly prohibited.
 */
package com.jslw.genz.ui

import android.content.Context
import android.graphics.Color
import android.net.Uri
import org.json.JSONObject

/**
 * JSLW Launcher's current theme (JSLW ecosystem): GEN-Z's lock screen can match it. Read from the launcher's
 * theme provider, which only apps signed with the JSL WORKS key may read.
 */
object LauncherTheme {
    private val PACKAGES = listOf("com.jslworks.launcher", "com.jslworks.launcher.tv")
    const val ACTION_CHANGED = "com.jslworks.theme.CHANGED"
    const val PERMISSION = "com.jslworks.permission.THEME"

    class Colors(val accent: Int, val text: Int, val muted: Int, val bg: Int, val dark: Boolean, val name: String)

    fun installed(c: Context) = PACKAGES.any { p -> try { c.packageManager.getPackageInfo(p, 0); true } catch (_: Exception) { false } }

    fun read(c: Context): Colors? {
        for (p in PACKAGES) try {
            c.contentResolver.query(Uri.parse("content://$p.theme"), null, null, null, null)?.use { cur ->
                if (cur.moveToFirst()) {
                    val o = JSONObject(cur.getString(0)); val col = o.getJSONObject("colors")
                    fun color(k: String, d: Int) = try { Color.parseColor(col.optString(k)) } catch (_: Exception) { d }
                    return Colors(color("accent", 0xFF7C4DFF.toInt()), color("text", Color.WHITE), color("muted", 0xB3FFFFFF.toInt()),
                        color("bg", Color.BLACK), o.optBoolean("dark", true), o.optString("name"))
                }
            }
        } catch (_: Throwable) {}
        return null
    }
}
