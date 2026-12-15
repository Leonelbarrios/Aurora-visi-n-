package com.example.ui.video

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.PopupMenu
import android.widget.TextView
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.core.FormatUtils
import com.example.databinding.DialogAddToPlaylistBinding
import com.example.databinding.DialogPlaylistNameBinding
import com.example.databinding.ItemPlaylistPickerBinding
import com.example.domain.model.VideoCollection
import com.example.domain.model.VideoItem
import com.example.performance.ArtworkCache
import com.example.ui.glass.GlassDialog
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

object VideoArtworkBinder {

    private const val TAG_KEY_URI = 0x7B020001
    private const val TAG_KEY_JOB = 0x7B020002
    private const val TAG_KEY_ATTACH_LISTENER = 0x7B020003
    private const val TAG_KEY_PENDING = 0x7B020004

    private data class PendingVideoRequest(
        val videoUri: String,
        val artworkCache: ArtworkCache,
        val targetWidthPx: Int,
        val targetHeightPx: Int
    )

    fun clear(
        imageView: ImageView,
        fallbackRes: Int = R.drawable.ic_video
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
        videoUri: String?,
        artworkCache: ArtworkCache,
        allowArtwork: Boolean,
        targetWidthPx: Int = 240,
        targetHeightPx: Int = 135,
        fallbackRes: Int = R.drawable.ic_video
    ) {
        (imageView.getTag(TAG_KEY_JOB) as? Job)?.cancel()
        imageView.setTag(TAG_KEY_JOB, null)
        imageView.setTag(TAG_KEY_URI, videoUri)

        if (!allowArtwork || videoUri.isNullOrBlank()) {
            imageView.setTag(TAG_KEY_PENDING, null)
            imageView.setImageResource(fallbackRes)
            imageView.scaleType = ImageView.ScaleType.CENTER_INSIDE
            return
        }

        val cacheKey = "vid_${videoUri}_${targetWidthPx}x${targetHeightPx}"
        val cached = artworkCache.getCached(cacheKey)
        if (cached != null && !cached.isRecycled) {
            imageView.setTag(TAG_KEY_PENDING, null)
            imageView.scaleType = ImageView.ScaleType.CENTER_CROP
            imageView.setImageBitmap(cached)
            return
        }

        imageView.setImageResource(fallbackRes)
        imageView.scaleType = ImageView.ScaleType.CENTER_INSIDE
        val pending = PendingVideoRequest(videoUri, artworkCache, targetWidthPx, targetHeightPx)
        imageView.setTag(TAG_KEY_PENDING, pending)

        if (imageView.getTag(TAG_KEY_ATTACH_LISTENER) == null) {
            val attachListener = object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    val img = v as? ImageView ?: return
                    val req = img.getTag(TAG_KEY_PENDING) as? PendingVideoRequest ?: return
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

    private fun startDecode(imageView: ImageView, req: PendingVideoRequest) {
        val owner = imageView.findViewTreeLifecycleOwner() ?: return
        val job = owner.lifecycleScope.launch {
            val bitmap = req.artworkCache.loadVideoThumbnail(
                req.videoUri,
                req.targetWidthPx,
                req.targetHeightPx
            )
            if (imageView.getTag(TAG_KEY_URI) == req.videoUri) {
                imageView.setTag(TAG_KEY_PENDING, null)
                if (bitmap != null && !bitmap.isRecycled) {
                    imageView.scaleType = ImageView.ScaleType.CENTER_CROP
                    imageView.setImageBitmap(bitmap)
                }
            }
        }
        imageView.setTag(TAG_KEY_JOB, job)
    }

    fun formatCompactMeta(video: VideoItem): String {
        val parts = ArrayList<String>(4)
        if (video.resolutionLabel.isNotBlank()) {
            parts.add(video.resolutionLabel)
        }
        if (video.sizeBytes > 0L) {
            parts.add(FormatUtils.formatFileSize(video.sizeBytes))
        }
        if (video.dateAddedSec > 0L) {
            val dateText = runCatching {
                DateFormat.getDateInstance(DateFormat.SHORT).format(Date(video.dateAddedSec * 1000L))
            }.getOrNull()
            if (!dateText.isNullOrBlank()) {
                parts.add(dateText)
            }
        }
        if (video.isSafSource) {
            parts.add("SAF")
        }
        return if (parts.isNotEmpty()) {
            parts.joinToString(" · ")
        } else {
            video.folderName.ifBlank { "Vídeo local" }
        }
    }

    fun showVideoPopupMenu(
        anchor: View,
        video: VideoItem,
        onPlayFromStart: () -> Unit,
        onResume: () -> Unit,
        onToggleFavorite: () -> Unit,
        onAddToCollection: () -> Unit,
        onShowInfo: () -> Unit,
        onShare: () -> Unit,
        onOpenFolder: (() -> Unit)? = null,
        onForgetProgress: (() -> Unit)? = null,
        onDelete: () -> Unit
    ) {
        PopupMenu(anchor.context, anchor).apply {
            var order = 0
            menu.add(0, 1, order++, if (video.hasMeaningfulResume) "Reproducir desde el principio" else "Reproducir")
            if (video.hasMeaningfulResume) {
                menu.add(
                    0,
                    2,
                    order++,
                    "Continuar desde ${FormatUtils.formatDuration(video.lastPositionMs)}"
                )
            }
            menu.add(
                0,
                3,
                order++,
                if (video.isFavorite) "Quitar de favoritos" else "Añadir a favoritos"
            )
            menu.add(0, 4, order++, "Añadir a colección")
            if (onForgetProgress != null && (video.hasMeaningfulResume || video.isCompleted || video.lastPlayedAtMs > 0L)) {
                menu.add(0, 9, order++, "Limpiar progreso")
            }
            menu.add(0, 5, order++, "Ver información")
            menu.add(0, 6, order++, "Compartir")
            if (onOpenFolder != null && video.folderPath.isNotBlank()) {
                menu.add(0, 7, order++, "Abrir carpeta de origen")
            }
            menu.add(0, 8, order++, "Eliminar")

            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    1 -> { onPlayFromStart(); true }
                    2 -> { onResume(); true }
                    3 -> { onToggleFavorite(); true }
                    4 -> { onAddToCollection(); true }
                    5 -> { onShowInfo(); true }
                    6 -> { onShare(); true }
                    7 -> { onOpenFolder?.invoke(); true }
                    8 -> { onDelete(); true }
                    9 -> { onForgetProgress?.invoke(); true }
                    else -> false
                }
            }
            show()
        }
    }

    fun showVideoInfoDialog(
        context: Context,
        video: VideoItem,
        onEvictThumbnail: (() -> Unit)? = null
    ) {
        val message = buildString {
            appendLine("Título: ${video.title}")
            if (video.displayName.isNotBlank() && video.displayName != video.title) {
                appendLine("Archivo: ${video.displayName}")
            }
            if (video.durationMs > 0L) {
                appendLine("Duración: ${FormatUtils.formatDuration(video.durationMs)}")
            }
            if (video.sizeBytes > 0L) {
                appendLine("Tamaño: ${FormatUtils.formatFileSize(video.sizeBytes)}")
            }
            if (video.resolutionLabel.isNotBlank()) {
                appendLine("Resolución: ${video.resolutionLabel}")
            }
            if (video.mimeType.isNotBlank()) {
                appendLine("Formato: ${video.mimeType}")
            }
            if (video.folderName.isNotBlank()) {
                appendLine("Carpeta: ${video.folderName}")
            }
            appendLine("Origen: ${if (video.isSafSource) "Carpeta SAF" else "MediaStore local"}")
            if (video.dateAddedSec > 0L) {
                val formattedDate = runCatching {
                    DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(video.dateAddedSec * 1000L))
                }.getOrNull()
                if (!formattedDate.isNullOrBlank()) {
                    appendLine("Fecha: $formattedDate")
                }
            }
            if (video.hasMeaningfulResume) {
                append("Progreso guardado: ${FormatUtils.formatDuration(video.lastPositionMs)}")
            } else if (video.isCompleted) {
                append("Estado: Reproducido completamente")
            }
        }.trimEnd()

        val builder = GlassDialog.builder(context)
            .setTitle("Información del vídeo")
            .setMessage(message)
            .setPositiveButton("Cerrar", null)
        if (onEvictThumbnail != null) {
            builder.setNeutralButton("Limpiar miniatura") { _, _ ->
                onEvictThumbnail()
            }
        }
        builder.show()
    }

    fun showCollectionNameDialog(
        context: Context,
        title: String = "Nueva colección",
        initialName: String = "",
        confirmLabel: String = "Crear",
        onConfirm: (String) -> Unit
    ) {
        val binding = DialogPlaylistNameBinding.inflate(LayoutInflater.from(context))
        binding.playlistNameInput.hint = "Nombre de la colección"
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

    fun showAddToCollectionSheet(
        context: Context,
        video: VideoItem,
        collections: List<VideoCollection>,
        onSelectCollection: (Long) -> Unit,
        onCreateNewCollection: (String) -> Unit
    ) {
        val dialog = BottomSheetDialog(context)
        val binding = DialogAddToPlaylistBinding.inflate(LayoutInflater.from(context))
        (binding.root.getChildAt(0) as? TextView)?.text = "Añadir a colección"
        binding.addPlaylistTrackLabel.text = video.title
        binding.btnDialogNewPlaylist.setText("Crear nueva colección y añadir")

        val adapter = VideoCollectionPickerAdapter(collections) { col ->
            onSelectCollection(col.id)
            dialog.dismiss()
        }
        binding.rvPickPlaylist.layoutManager = LinearLayoutManager(context)
        binding.rvPickPlaylist.adapter = adapter

        binding.btnDialogNewPlaylist.setOnClickListener {
            dialog.dismiss()
            showCollectionNameDialog(
                context = context,
                title = "Nueva colección de vídeo",
                confirmLabel = "Crear y añadir"
            ) { name ->
                onCreateNewCollection(name)
            }
        }

        dialog.setContentView(binding.root)
        dialog.window?.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            ?.setBackgroundResource(R.drawable.bg_glass_sheet)
        dialog.show()
    }

    fun shareVideo(context: Context, video: VideoItem): Boolean {
        return runCatching {
            val uri = Uri.parse(video.contentUri)
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = video.mimeType.ifBlank { "video/*" }
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_TITLE, video.title)
                putExtra(Intent.EXTRA_SUBJECT, video.title)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(sendIntent, "Compartir vídeo").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            true
        }.getOrDefault(false)
    }
}

private class VideoCollectionPickerAdapter(
    private val collections: List<VideoCollection>,
    private val onSelect: (VideoCollection) -> Unit
) : RecyclerView.Adapter<VideoCollectionPickerAdapter.PickerViewHolder>() {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PickerViewHolder {
        val binding = ItemPlaylistPickerBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return PickerViewHolder(binding)
    }

    override fun onBindViewHolder(holder: PickerViewHolder, position: Int) {
        val col = collections[position]
        holder.binding.pickerPlaylistName.text = col.name
        val count = col.videos.size
        holder.binding.pickerPlaylistCount.text = if (count == 1) "1 vídeo" else "$count vídeos"
        holder.binding.root.setOnClickListener { onSelect(col) }
    }

    override fun getItemCount(): Int = collections.size

    class PickerViewHolder(val binding: ItemPlaylistPickerBinding) : RecyclerView.ViewHolder(binding.root)
}
