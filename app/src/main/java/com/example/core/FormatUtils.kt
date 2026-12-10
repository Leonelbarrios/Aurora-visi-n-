package com.example.core

import android.app.ActivityManager
import android.content.Context
import java.util.Calendar
import java.util.Locale

object FormatUtils {

    fun formatDuration(ms: Long): String {
        if (ms <= 0L) return "0:00"
        val totalSeconds = ms / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.getDefault(), "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.getDefault(), "%d:%02d", minutes, seconds)
        }
    }

    fun formatFileSize(bytes: Long): String {
        if (bytes <= 0L) return "0 KB"
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1.0) {
            String.format(Locale.getDefault(), "%.1f MB", mb)
        } else {
            val kb = bytes / 1024.0
            String.format(Locale.getDefault(), "%.0f KB", kb)
        }
    }

    fun formatFrequency(hz: Int): String {
        return if (hz >= 1000) {
            val khz = hz / 1000.0
            if (khz == khz.toInt().toDouble()) {
                "${khz.toInt()}kHz"
            } else {
                String.format(Locale.getDefault(), "%.1fkHz", khz)
            }
        } else {
            "${hz}Hz"
        }
    }

    fun getGreeting(): String {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return when (hour) {
            in 5..11 -> "Buenos días"
            in 12..18 -> "Buenas tardes"
            else -> "Buenas noches"
        }
    }
}

object DeviceTierHelper {
    data class HardwareInfo(
        val totalRamMb: Long,
        val isLowRamDevice: Boolean,
        val recommendedUltraLight: Boolean
    )

    fun inspect(context: Context): HardwareInfo {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)
        val totalMb = memInfo.totalMem / (1024L * 1024L)
        val isLowRam = am?.isLowRamDevice ?: (totalMb in 1L..2560L)
        val recommended = isLowRam || (totalMb in 1L..2560L)
        return HardwareInfo(
            totalRamMb = totalMb,
            isLowRamDevice = isLowRam,
            recommendedUltraLight = recommended
        )
    }
}
