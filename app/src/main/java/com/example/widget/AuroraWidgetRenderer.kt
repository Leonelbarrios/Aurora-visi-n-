package com.example.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.view.View
import android.widget.RemoteViews
import com.example.MainActivity
import com.example.R
import com.example.domain.model.AuroraThemePreset
import com.example.ui.common.AuroraThemeResolver

object AuroraWidgetRenderer {

    fun buildSmall(
        context: Context,
        state: AuroraWidgetState,
        artwork: Bitmap? = null,
        receiverClass: Class<*> = AuroraWidgetSmallProvider::class.java
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_aurora_4x1)
        applyCommon(context, views, state, artwork, isLarge = false, receiverClass = receiverClass)
        return views
    }

    fun buildLarge(
        context: Context,
        state: AuroraWidgetState,
        artwork: Bitmap? = null,
        receiverClass: Class<*> = AuroraWidgetLargeProvider::class.java
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_aurora_4x2)
        applyCommon(context, views, state, artwork, isLarge = true, receiverClass = receiverClass)
        return views
    }

    /**
     * Scales down any artwork strictly into <= 144px RGB_565 to stay well below Binder transaction limits (~41 KB max).
     */
    fun toBinderSafeBitmap(source: Bitmap?, maxPx: Int = AuroraWidgetState.MAX_WIDGET_ARTWORK_PX): Bitmap? {
        if (source == null || source.isRecycled || source.width <= 0 || source.height <= 0) return null
        val safeMax = maxPx.coerceIn(48, AuroraWidgetState.MAX_WIDGET_ARTWORK_PX)
        val longest = maxOf(source.width, source.height)
        val needsResize = longest > safeMax
        val target = if (needsResize) {
            val scale = safeMax.toFloat() / longest.toFloat()
            val w = (source.width * scale).toInt().coerceAtLeast(1)
            val h = (source.height * scale).toInt().coerceAtLeast(1)
            runCatching { Bitmap.createScaledBitmap(source, w, h, true) }.getOrNull() ?: return null
        } else {
            source
        }
        return if (target.config != Bitmap.Config.RGB_565) {
            runCatching { target.copy(Bitmap.Config.RGB_565, false) }.getOrNull() ?: target
        } else {
            target
        }
    }

    private fun applyCommon(
        context: Context,
        views: RemoteViews,
        state: AuroraWidgetState,
        artwork: Bitmap?,
        isLarge: Boolean,
        receiverClass: Class<*>
    ) {
        val isLight = !state.isGamingExtreme && state.themePreset.isLight
        val isAmoled = state.isGamingExtreme || state.themePreset == AuroraThemePreset.AMOLED_BLACK
        val bgRes = when {
            isAmoled -> R.drawable.bg_widget_amoled
            isLight -> R.drawable.bg_widget_light
            else -> R.drawable.bg_widget_dark
        }
        views.setInt(R.id.widget_root, "setBackgroundResource", bgRes)

        val primaryText = if (isLight) Color.rgb(15, 23, 42) else Color.rgb(244, 247, 252)
        val secondaryText = if (isLight) Color.rgb(71, 85, 105) else Color.rgb(148, 163, 184)
        val accentColor = if (state.isGamingExtreme) {
            Color.rgb(16, 185, 129)
        } else {
            AuroraThemeResolver.previewAccentColorForPreset(state.themePreset)
        }

        val resolvedTitle = when {
            !state.title.isNullOrBlank() -> state.title
            state.isStopped -> context.getString(R.string.widget_idle_title)
            else -> context.getString(R.string.np_unknown_title)
        }
        val resolvedArtist = when {
            !state.isSessionConnected && !state.title.isNullOrBlank() ->
                context.getString(R.string.mini_status_disconnected) + " · " +
                    (state.artist?.takeIf { it.isNotBlank() } ?: context.getString(R.string.np_unknown_artist))
            !state.artist.isNullOrBlank() -> state.artist
            state.isStopped -> context.getString(R.string.widget_idle_subtitle)
            else -> context.getString(R.string.np_unknown_artist)
        }

        views.setTextViewText(R.id.widget_title, resolvedTitle)
        views.setTextColor(R.id.widget_title, primaryText)
        views.setTextViewText(R.id.widget_artist, resolvedArtist)
        views.setTextColor(R.id.widget_artist, secondaryText)

        if (isLarge) {
            val brandText = if (state.isGamingExtreme) {
                context.getString(R.string.widget_brand_gaming)
            } else {
                context.getString(R.string.widget_brand_label)
            }
            views.setTextViewText(R.id.widget_brand, brandText)
            views.setTextColor(R.id.widget_brand, accentColor)

            val album = state.album?.takeIf { it.isNotBlank() }
            if (album != null) {
                views.setViewVisibility(R.id.widget_album, View.VISIBLE)
                views.setTextViewText(R.id.widget_album, album)
                views.setTextColor(R.id.widget_album, secondaryText)
            } else {
                views.setViewVisibility(R.id.widget_album, View.GONE)
            }

            if (state.showProgress && !state.isGamingExtreme && state.durationMs > 0L) {
                views.setViewVisibility(R.id.widget_progress, View.VISIBLE)
                views.setProgressBar(R.id.widget_progress, 1000, state.progressPermille, false)
            } else if (state.showProgress && !state.isGamingExtreme) {
                views.setViewVisibility(R.id.widget_progress, View.VISIBLE)
                views.setProgressBar(R.id.widget_progress, 1000, 0, false)
            } else {
                views.setViewVisibility(R.id.widget_progress, View.GONE)
            }
        }

        val showArt = state.showArtwork && !state.isGamingExtreme
        if (showArt) {
            views.setViewVisibility(R.id.widget_artwork, View.VISIBLE)
            val safeBmp = toBinderSafeBitmap(artwork)
            if (safeBmp != null && !safeBmp.isRecycled) {
                views.setImageViewBitmap(R.id.widget_artwork, safeBmp)
            } else {
                views.setImageViewResource(R.id.widget_artwork, R.drawable.ic_music_note)
                views.setInt(R.id.widget_artwork, "setColorFilter", accentColor)
            }
        } else {
            views.setViewVisibility(R.id.widget_artwork, View.GONE)
        }

        views.setImageViewResource(
            R.id.widget_btn_play_pause,
            if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play
        )
        views.setContentDescription(
            R.id.widget_btn_play_pause,
            context.getString(if (state.isPlaying) R.string.np_cd_pause else R.string.np_cd_play)
        )
        views.setInt(R.id.widget_btn_prev, "setColorFilter", primaryText)
        views.setInt(R.id.widget_btn_next, "setColorFilter", primaryText)
        views.setInt(R.id.widget_btn_play_pause, "setColorFilter", Color.rgb(244, 247, 252))

        val openIntent = Intent(context, MainActivity::class.java).apply {
            action = MainActivity.ACTION_OPEN_NOW_PLAYING
            putExtra(MainActivity.EXTRA_OPEN_NOW_PLAYING, true)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            context,
            if (isLarge) 4200 else 4100,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        views.setOnClickPendingIntent(R.id.widget_meta_block, openPending)
        views.setOnClickPendingIntent(R.id.widget_artwork, openPending)

        views.setOnClickPendingIntent(
            R.id.widget_btn_prev,
            actionPendingIntent(context, receiverClass, AuroraWidgetDispatcher.ACTION_PREV, if (isLarge) 4201 else 4101)
        )
        views.setOnClickPendingIntent(
            R.id.widget_btn_play_pause,
            actionPendingIntent(context, receiverClass, AuroraWidgetDispatcher.ACTION_PLAY_PAUSE, if (isLarge) 4202 else 4102)
        )
        views.setOnClickPendingIntent(
            R.id.widget_btn_next,
            actionPendingIntent(context, receiverClass, AuroraWidgetDispatcher.ACTION_NEXT, if (isLarge) 4203 else 4103)
        )
    }

    private fun actionPendingIntent(
        context: Context,
        receiverClass: Class<*>,
        action: String,
        requestCode: Int
    ): PendingIntent {
        val intent = Intent(context, receiverClass).apply {
            this.action = action
            setPackage(context.packageName)
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
