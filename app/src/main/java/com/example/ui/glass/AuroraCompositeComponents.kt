package com.example.ui.glass

import android.content.Context
import android.graphics.Color
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.widget.TextViewCompat
import com.example.R
import com.example.domain.model.Track
import com.example.domain.model.VideoItem
import com.example.performance.ArtworkCache
import com.example.ui.common.AuroraThemeColors
import com.example.ui.common.ArtworkBinder
import com.example.ui.video.VideoArtworkBinder
import com.google.android.material.imageview.ShapeableImageView
import com.google.android.material.shape.CornerFamily
import com.google.android.material.shape.ShapeAppearanceModel

class AuroraGlassCard @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : GlassCard(context, attrs, defStyleAttr)

class AuroraGlassButton @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : GlassButton(context, attrs, defStyleAttr)

class AuroraGlassIconButton @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : GlassIconButton(context, attrs, defStyleAttr)

class AuroraGlassTab @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : GlassTab(context, attrs, defStyleAttr)

class AuroraGlassSlider @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = androidx.appcompat.R.attr.seekBarStyle
) : GlassSlider(context, attrs, defStyleAttr)

class AuroraGlassSwitch @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : GlassSwitch(context, attrs)

class AuroraGlassBottomBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : GlassNavigationBar(context, attrs, defStyleAttr)

class AuroraMiniPlayer @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : GlassMiniPlayer(context, attrs, defStyleAttr)

typealias AuroraGlassDialog = GlassDialog
typealias AuroraGlassSheet = GlassSheet

/**
 * Reusable square artwork frame supporting both single track cover and 2x2 playlist collage
 * backed by the bounded RGB_565 [ArtworkCache].
 */
class AuroraArtworkView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    private val singleImage = ShapeableImageView(context)
    private val collageContainer = LinearLayout(context)
    private val collageCells = Array(4) { ImageView(context) }

    var cornerRadiusDp: Int = 14
        set(value) {
            field = value
            applyCornerRadius(value)
        }

    init {
        if (attrs != null) {
            val ta = context.obtainStyledAttributes(attrs, R.styleable.AuroraGlassView)
            val radiusPx = ta.getDimensionPixelSize(R.styleable.AuroraGlassView_glassCornerRadius, -1)
            if (radiusPx > 0) {
                cornerRadiusDp = (radiusPx / context.resources.displayMetrics.density).toInt().coerceAtLeast(6)
            }
            ta.recycle()
        }

        singleImage.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        singleImage.scaleType = ImageView.ScaleType.CENTER_CROP
        singleImage.setBackgroundResource(R.drawable.bg_artwork_frame)
        applyCornerRadius(cornerRadiusDp)

        collageContainer.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        collageContainer.orientation = LinearLayout.VERTICAL
        collageContainer.visibility = View.GONE

        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val bottomRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        collageCells.forEachIndexed { idx, cell ->
            cell.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            cell.scaleType = ImageView.ScaleType.CENTER_CROP
            cell.setBackgroundColor(
                AuroraThemeColors.resolve(context, R.attr.auroraColorCardSolid, R.color.aurora_graphite_surface)
            )
            if (idx < 2) topRow.addView(cell) else bottomRow.addView(cell)
        }
        collageContainer.addView(topRow)
        collageContainer.addView(bottomRow)

        addView(singleImage)
        addView(collageContainer)
    }

    private fun applyCornerRadius(dp: Int) {
        val radiusPx = dp * context.resources.displayMetrics.density
        singleImage.shapeAppearanceModel = ShapeAppearanceModel.builder()
            .setAllCorners(CornerFamily.ROUNDED, radiusPx)
            .build()
    }

    fun bindSingle(
        trackUri: String?,
        artworkUri: String?,
        artworkCache: ArtworkCache,
        allowArtwork: Boolean,
        targetPx: Int = 160,
        @DrawableRes fallbackRes: Int = R.drawable.ic_music_note
    ) {
        collageContainer.visibility = View.GONE
        singleImage.visibility = View.VISIBLE
        ArtworkBinder.bind(
            imageView = singleImage,
            trackUri = trackUri,
            artworkUri = artworkUri,
            artworkCache = artworkCache,
            allowArtwork = allowArtwork,
            targetPx = targetPx,
            fallbackRes = fallbackRes
        )
    }

    fun bindPlaylistCollage(
        tracks: List<Track>,
        artworkCache: ArtworkCache,
        allowArtwork: Boolean,
        @DrawableRes emptyFallbackRes: Int = R.drawable.ic_playlists
    ) {
        val uniqueCandidates = tracks.distinctBy { it.artworkUri ?: it.contentUri }.take(4)
        if (!allowArtwork || uniqueCandidates.size < 2) {
            collageCells.forEach { ArtworkBinder.clear(it) }
            val first = uniqueCandidates.firstOrNull()
            bindSingle(
                trackUri = first?.contentUri,
                artworkUri = first?.artworkUri,
                artworkCache = artworkCache,
                allowArtwork = allowArtwork,
                targetPx = 192,
                fallbackRes = emptyFallbackRes
            )
            return
        }

        ArtworkBinder.clear(singleImage, emptyFallbackRes)
        singleImage.visibility = View.GONE
        collageContainer.visibility = View.VISIBLE
        collageContainer.clipToOutline = true

        for (i in 0 until 4) {
            val cell = collageCells[i]
            val candidate = uniqueCandidates.getOrNull(i)
            if (candidate != null) {
                ArtworkBinder.bind(
                    imageView = cell,
                    trackUri = candidate.contentUri,
                    artworkUri = candidate.artworkUri,
                    artworkCache = artworkCache,
                    allowArtwork = true,
                    targetPx = 96,
                    fallbackRes = R.drawable.ic_music_note
                )
            } else {
                ArtworkBinder.clear(cell)
            }
        }
    }

    fun bindVideoCollage(
        videos: List<VideoItem>,
        artworkCache: ArtworkCache,
        allowArtwork: Boolean,
        @DrawableRes emptyFallbackRes: Int = R.drawable.ic_video
    ) {
        val candidates = videos.distinctBy { it.contentUri }.take(4)
        if (!allowArtwork || candidates.size < 2) {
            collageCells.forEach { VideoArtworkBinder.clear(it, emptyFallbackRes) }
            val first = candidates.firstOrNull()
            collageContainer.visibility = View.GONE
            singleImage.visibility = View.VISIBLE
            VideoArtworkBinder.bind(
                imageView = singleImage,
                videoUri = first?.contentUri,
                artworkCache = artworkCache,
                allowArtwork = allowArtwork,
                targetWidthPx = 192,
                targetHeightPx = 192,
                fallbackRes = emptyFallbackRes
            )
            return
        }

        VideoArtworkBinder.clear(singleImage, emptyFallbackRes)
        singleImage.visibility = View.GONE
        collageContainer.visibility = View.VISIBLE
        collageContainer.clipToOutline = true

        for (i in 0 until 4) {
            val cell = collageCells[i]
            val candidate = candidates.getOrNull(i)
            if (candidate != null) {
                VideoArtworkBinder.bind(
                    imageView = cell,
                    videoUri = candidate.contentUri,
                    artworkCache = artworkCache,
                    allowArtwork = true,
                    targetWidthPx = 96,
                    targetHeightPx = 96,
                    fallbackRes = emptyFallbackRes
                )
            } else {
                VideoArtworkBinder.clear(cell, emptyFallbackRes)
            }
        }
    }

    fun asImageView(): ImageView = singleImage
}

/**
 * Reusable accessible section heading with optional right-aligned action link ("Ver todo").
 */
class AuroraSectionHeader @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    private val titleView = TextView(context)
    private val actionView = TextView(context)

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val minTouch = GlassMotion.dp(context, 48)
        minimumHeight = minTouch

        titleView.layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        TextViewCompat.setTextAppearance(titleView, R.style.TextAppearance_Aurora_SectionTitle)
        titleView.isSingleLine = true
        titleView.ellipsize = android.text.TextUtils.TruncateAt.END
        titleView.setTextColor(
            AuroraThemeColors.resolve(context, R.attr.auroraColorTextPrimary, R.color.aurora_soft_white)
        )
        ViewCompat.setAccessibilityHeading(titleView, true)

        actionView.layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, minTouch)
        actionView.minimumWidth = minTouch
        actionView.gravity = Gravity.CENTER
        TextViewCompat.setTextAppearance(actionView, R.style.TextAppearance_Aurora_Caption)
        actionView.textSize = 13f
        actionView.isSingleLine = true
        actionView.setTextColor(
            AuroraThemeColors.resolve(context, R.attr.auroraColorAccent, R.color.aurora_ice_cyan)
        )
        actionView.setTypeface(actionView.typeface, android.graphics.Typeface.BOLD)
        actionView.setPadding(GlassMotion.dp(context, 10), 0, GlassMotion.dp(context, 4), 0)
        actionView.isClickable = true
        actionView.isFocusable = true
        actionView.setBackgroundResource(R.drawable.bg_row_flat_selector)
        actionView.visibility = View.GONE

        addView(titleView)
        addView(actionView)

        if (attrs != null) {
            val ta = context.obtainStyledAttributes(attrs, R.styleable.AuroraGlassView)
            ta.getString(R.styleable.AuroraGlassView_glassText)?.let { titleView.text = it }
            ta.getString(R.styleable.AuroraGlassView_glassActionText)?.let { setAction(it, null) }
            ta.recycle()
        }
    }

    fun setTitle(text: CharSequence) {
        titleView.text = text
    }

    fun setAction(label: CharSequence?, onClick: (() -> Unit)?) {
        if (label.isNullOrBlank()) {
            actionView.visibility = View.GONE
            actionView.setOnClickListener(null)
        } else {
            actionView.text = label
            actionView.contentDescription = label
            actionView.visibility = View.VISIBLE
            actionView.setOnClickListener { onClick?.invoke() }
        }
    }
}

/**
 * Level 2 flat interactive list row (transparent resting state, static ripple & selected tint)
 * avoiding GlassCard inflation, runtime GradientDrawable mutation, and borders on 60Hz lists.
 */
class AuroraTrackRow @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {
    init {
        if (attrs != null) {
            val oriTa = context.obtainStyledAttributes(attrs, intArrayOf(android.R.attr.orientation))
            orientation = oriTa.getInt(0, HORIZONTAL)
            oriTa.recycle()
        } else {
            orientation = HORIZONTAL
        }
        isClickable = true
        isFocusable = true
        minimumHeight = GlassMotion.dp(context, 48)
        elevation = 0f
        setBackgroundResource(R.drawable.bg_row_flat_selector)
    }
}

class AuroraPlaylistCard @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : GlassCard(context, attrs, defStyleAttr)
