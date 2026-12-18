package com.example.ui.common

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.PopupMenu
import androidx.core.content.ContextCompat
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.R
import com.example.core.FormatUtils
import com.example.databinding.DialogAddToPlaylistBinding
import com.example.databinding.DialogPlaylistNameBinding
import com.example.domain.model.Playlist
import com.example.domain.model.Track
import com.example.performance.ArtworkCache
import com.example.ui.glass.GlassDialog
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

object ArtworkBinder {

    private const val TAG_KEY_URI = 0x7A010001
    private const val TAG_KEY_JOB = 0x7A010002
    private const val TAG_KEY_ATTACH_LISTENER = 0x7A010003
    private const val TAG_KEY_PENDING = 0x7A010004

    private data class PendingTrackRequest(
        val trackUri: String,
        val artworkUri: String?,
        val artworkCache: ArtworkCache,
        val targetPx: Int
    )

    fun clear(
        imageView: ImageView,
        fallbackRes: Int = R.drawable.ic_music_note
    ) {
        (imageView.getTag(TAG_KEY_JOB) as? Job)?.cancel()
        imageView.setTag(TAG_KEY_JOB, null)
        imageView.setTag(TAG_KEY_PENDING, null)
        imageView.setTag(TAG_KEY_URI, null)
        imageView.setImageResource(fallbackRes)
        imageView.scaleType = ImageView.ScaleType.CENTER_INSIDE
    }

    fun bind(
        imageView: ImageView,
        trackUri: String?,
        artworkUri: String?,
        artworkCache: ArtworkCache,
        allowArtwork: Boolean,
        targetPx: Int = 144,
        fallbackRes: Int = R.drawable.ic_music_note
    ) {
        (imageView.getTag(TAG_KEY_JOB) as? Job)?.cancel()
        imageView.setTag(TAG_KEY_JOB, null)
        imageView.setTag(TAG_KEY_URI, trackUri)

        if (!allowArtwork || trackUri.isNullOrBlank()) {
            imageView.setTag(TAG_KEY_PENDING, null)
            imageView.setImageResource(fallbackRes)
            imageView.scaleType = ImageView.ScaleType.CENTER_INSIDE
            return
        }

        val safeTargetPx = targetPx.coerceIn(48, ArtworkCache.MAX_ARTWORK_PX)
        val cacheKey = "${artworkUri ?: trackUri}_$safeTargetPx"
        val cached = artworkCache.getCached(cacheKey)
        if (cached != null && !cached.isRecycled) {
            imageView.setTag(TAG_KEY_PENDING, null)
            imageView.scaleType = ImageView.ScaleType.CENTER_CROP
            imageView.setImageBitmap(cached)
            return
        }

        val largerPeek = artworkCache.peekCachedBitmap(trackUri, artworkUri)
        if (largerPeek != null && !largerPeek.isRecycled) {
            imageView.scaleType = ImageView.ScaleType.CENTER_CROP
            imageView.setImageBitmap(largerPeek)
        } else {
            imageView.setImageResource(fallbackRes)
            imageView.scaleType = ImageView.ScaleType.CENTER_INSIDE
        }

        val pending = PendingTrackRequest(trackUri, artworkUri, artworkCache, safeTargetPx)
        imageView.setTag(TAG_KEY_PENDING, pending)

        if (imageView.getTag(TAG_KEY_ATTACH_LISTENER) == null) {
            val attachListener = object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    val img = v as? ImageView ?: return
                    val req = img.getTag(TAG_KEY_PENDING) as? PendingTrackRequest ?: return
                    if ((img.getTag(TAG_KEY_JOB) as? Job)?.isActive == true) return
                    startDecode(img, req)
                }

                override fun onViewDetachedFromWindow(v: View) {
                    (v.getTag(TAG_KEY_JOB) as? Job)?.cancel()
                    v.setTag(TAG_KEY_JOB, null)
                }
            }
            imageView.addOnAttachStateChangeListener(attachListener)
            imageView.setTag(TAG_KEY_ATTACH_LISTENER, attachListener)
        }

        startDecode(imageView, pending)
    }

    private fun startDecode(imageView: ImageView, req: PendingTrackRequest) {
        val owner = imageView.findViewTreeLifecycleOwner() ?: return
        val job = owner.lifecycleScope.launch {
            val bitmap = req.artworkCache.loadThumbnail(req.trackUri, req.artworkUri, req.targetPx)
            if (imageView.getTag(TAG_KEY_URI) == req.trackUri) {
                imageView.setTag(TAG_KEY_PENDING, null)
                if (bitmap != null && !bitmap.isRecycled) {
                    imageView.scaleType = ImageView.ScaleType.CENTER_CROP
                    imageView.setImageBitmap(bitmap)
                }
            }
        }
        imageView.setTag(TAG_KEY_JOB, job)
    }

    fun showTrackPopupMenu(
        anchor: View,
        isFavorite: Boolean,
        onPlayNext: () -> Unit,
        onAddToPlaylist: () -> Unit,
        onToggleFavorite: () -> Unit,
        onPlayNow: (() -> Unit)? = null,
        onAddToQueueEnd: (() -> Unit)? = null,
        onGoToAlbum: (() -> Unit)? = null,
        onGoToArtist: (() -> Unit)? = null,
        onShowInfo: (() -> Unit)? = null
    ) {
        PopupMenu(anchor.context, anchor).apply {
            var order = 0
            if (onPlayNow != null) {
                menu.add(0, 6, order++, "Reproducir")
            }
            menu.add(0, 1, order++, "Reproducir a continuación")
            if (onAddToQueueEnd != null) {
                menu.add(0, 4, order++, "Agregar a cola")
            }
            menu.add(
                0,
                3,
                order++,
                if (isFavorite) "Quitar de favoritos" else "Agregar a favoritos"
            )
            menu.add(0, 2, order++, "Agregar a playlist")
            if (onGoToAlbum != null) {
                menu.add(0, 7, order++, "Ir al álbum")
            }
            if (onGoToArtist != null) {
                menu.add(0, 8, order++, "Ir al artista")
            }
            if (onShowInfo != null) {
                menu.add(0, 5, order++, "Información")
            }
            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    1 -> { onPlayNext(); true }
                    2 -> { onAddToPlaylist(); true }
                    3 -> { onToggleFavorite(); true }
                    4 -> { onAddToQueueEnd?.invoke(); true }
                    5 -> { onShowInfo?.invoke(); true }
                    6 -> { onPlayNow?.invoke(); true }
                    7 -> { onGoToAlbum?.invoke(); true }
                    8 -> { onGoToArtist?.invoke(); true }
                    else -> false
                }
            }
            show()
        }
    }

    fun showTrackInfoDialog(
        context: Context,
        track: Track,
        onEvictArtwork: (() -> Unit)? = null
    ) {
        val message = buildString {
            appendLine("Título: ${track.title}")
            appendLine("Artista: ${track.artist}")
            appendLine("Álbum: ${track.album}")
            if (track.genre.isNotBlank()) appendLine("Género: ${track.genre}")
            appendLine("Duración: ${FormatUtils.formatDuration(track.durationMs)}")
            appendLine("Tamaño: ${FormatUtils.formatFileSize(track.sizeBytes)}")
            if (track.mimeType.isNotBlank()) appendLine("Formato: ${track.mimeType}")
            appendLine("Origen: ${if (track.isSafSource) "Carpeta SAF" else "MediaStore local"}")
            if (track.folderName.isNotBlank()) append("Carpeta: ${track.folderName}")
        }
        val builder = GlassDialog.builder(context)
            .setTitle("Información de la pista")
            .setMessage(message)
            .setPositiveButton("Cerrar", null)
        if (onEvictArtwork != null) {
            builder.setNeutralButton("Limpiar carátula") { _, _ ->
                onEvictArtwork()
            }
        }
        builder.show()
    }

    fun showPlaylistNameDialog(
        context: Context,
        title: String,
        initialName: String = "",
        confirmLabel: String = "Guardar",
        onConfirm: (String) -> Unit
    ) {
        val binding = DialogPlaylistNameBinding.inflate(LayoutInflater.from(context))
        binding.playlistNameInput.setText(initialName)
        GlassDialog.builder(context)
            .setTitle(title)
            .setView(binding.root)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton(confirmLabel) { _, _ ->
                val text = binding.playlistNameInput.text?.toString()?.trim().orEmpty()
                if (text.isNotEmpty()) {
                    onConfirm(text)
                }
            }
            .show()
    }

    fun showAddToPlaylistSheet(
        context: Context,
        track: Track,
        playlists: List<Playlist>,
        onSelectPlaylist: (Long) -> Unit,
        onCreateNewPlaylist: (String) -> Unit
    ) {
        showAddMultipleToPlaylistSheet(
            context = context,
            headerLabel = "${track.title} · ${track.artist}",
            playlists = playlists,
            onSelectPlaylist = onSelectPlaylist,
            onCreateNewPlaylist = onCreateNewPlaylist
        )
    }

    fun showAddMultipleToPlaylistSheet(
        context: Context,
        headerLabel: String,
        playlists: List<Playlist>,
        onSelectPlaylist: (Long) -> Unit,
        onCreateNewPlaylist: (String) -> Unit
    ) {
        val dialog = BottomSheetDialog(context)
        val binding = DialogAddToPlaylistBinding.inflate(LayoutInflater.from(context))
        binding.addPlaylistTrackLabel.text = headerLabel

        val adapter = com.example.ui.adapter.PlaylistPickerAdapter(playlists) { playlist ->
            onSelectPlaylist(playlist.id)
            dialog.dismiss()
        }
        binding.rvPickPlaylist.layoutManager = LinearLayoutManager(context)
        binding.rvPickPlaylist.adapter = adapter

        binding.btnDialogNewPlaylist.setOnClickListener {
            dialog.dismiss()
            showPlaylistNameDialog(
                context = context,
                title = "Nueva playlist",
                confirmLabel = "Crear y añadir"
            ) { name ->
                onCreateNewPlaylist(name)
            }
        }
        dialog.setContentView(binding.root)
        dialog.window?.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            ?.setBackgroundResource(R.drawable.bg_glass_sheet)
        dialog.show()
    }

    fun dp(context: Context, value: Int): Int {
        return (value * context.resources.displayMetrics.density).toInt()
    }
}

fun ImageView.setTintColor(colorRes: Int) {
    setColorFilter(ContextCompat.getColor(context, colorRes))
}
