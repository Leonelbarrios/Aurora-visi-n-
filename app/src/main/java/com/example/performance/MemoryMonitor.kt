package com.example.performance

import android.content.Context
import android.os.Debug
import com.example.core.DeviceTierHelper
import com.example.domain.model.GamingProfile
import com.example.domain.model.MemoryTelemetry

class MemoryMonitor(
    private val context: Context,
    private val artworkCache: ArtworkCache
) {
    private val hardwareInfo = DeviceTierHelper.inspect(context)

    fun captureTelemetry(gamingProfile: GamingProfile): MemoryTelemetry {
        val debugMemInfo = Debug.MemoryInfo()
        Debug.getMemoryInfo(debugMemInfo)
        val pssKb = debugMemInfo.totalPss.toLong()

        val runtime = Runtime.getRuntime()
        val usedBytes = runtime.totalMemory() - runtime.freeMemory()
        val maxBytes = runtime.maxMemory()
        val (cacheSizeKb, cacheMaxKb) = artworkCache.stats()

        return MemoryTelemetry(
            pssKb = pssKb,
            javaHeapUsedMb = usedBytes / (1024f * 1024f),
            javaHeapMaxMb = maxBytes / (1024f * 1024f),
            artworkCacheSizeKb = cacheSizeKb,
            artworkCacheMaxKb = cacheMaxKb,
            cachedThumbnails = artworkCache.cachedCount(),
            isLowRamHardware = hardwareInfo.isLowRamDevice,
            totalDeviceRamMb = hardwareInfo.totalRamMb,
            activeGamingProfile = gamingProfile
        )
    }
}
