package app.zenbrowser.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.zenbrowser.android.downloads.DetectedVideo
import app.zenbrowser.android.downloads.FileDownloadManager
import app.zenbrowser.android.downloads.VideoInspectResult
import app.zenbrowser.android.downloads.VideoQuality

@Composable
fun VideoDownloaderScreen(
    inspectState: VideoInspectResult?,
    isInspecting: Boolean,
    onInspectUrl: (String) -> Unit,
    onDownload: (DetectedVideo) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    var urlInput by remember { mutableStateOf("") }

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("video_back_button")) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
            }
            Text("Video downloader", style = MaterialTheme.typography.headlineMedium)
        }

        Box(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 600.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 22.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                Text(
                    text = "Paste a YouTube link or a direct video link to check it before saving.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    label = { Text("Video URL") },
                    placeholder = { Text("https://youtu.be/… or https://example.org/video.mp4") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = { if (urlInput.isNotBlank()) onInspectUrl(urlInput) }
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("video_url_input")
                )

                Button(
                    onClick = { onInspectUrl(urlInput) },
                    enabled = urlInput.isNotBlank() && !isInspecting,
                    shape = RoundedCornerShape(50),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("inspect_video_button")
                ) {
                    if (isInspecting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {
                        Icon(Icons.Outlined.VideoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(if (isInspecting) "Inspecting…" else "Inspect URL")
                }

                when (inspectState) {
                    is VideoInspectResult.Supported -> {
                        val video = inspectState.video
                        var selectedQuality by remember(video.url) { mutableStateOf(video.quality) }
                        EditorialCard {
                            Column(
                                modifier = Modifier.padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                SectionEyebrow("Ready to download")
                                Text(video.filename, style = MaterialTheme.typography.titleLarge)
                                Text(
                                    text = "${video.formatLabel} · ${video.sourceDomain} · ${FileDownloadManager.formatBytes(video.contentLengthBytes)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (video.note.isNotBlank()) {
                                    Text(
                                        text = video.note,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.secondary
                                    )
                                }
                                if (video.requiresExtractor) {
                                    VideoQualityChips(
                                        selected = selectedQuality,
                                        onSelect = { selectedQuality = it }
                                    )
                                }
                                Button(
                                    onClick = { onDownload(video.copy(quality = selectedQuality)) },
                                    shape = RoundedCornerShape(50),
                                    modifier = Modifier.testTag("confirm_video_download_button")
                                ) {
                                    Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Start download")
                                }
                            }
                        }
                    }

                    is VideoInspectResult.Unsupported -> {
                        EditorialCard {
                            Column(
                                modifier = Modifier.padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "Unsupported link",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.error
                                )
                                Text(
                                    text = inspectState.reason,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    null -> Unit
                }

                // Transparent capabilities & legal limitations card
                EditorialCard {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Outlined.Info,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Supported formats & limitations", style = MaterialTheme.typography.titleSmall)
                        }
                        Text(
                            text = "Supports YouTube video links (single videos, with a quality choice or MP3 audio), direct MP4, WebM, 3GP, M4V, MOV files, and unencrypted HLS (M3U8) playlists (up to 1000 segments / 500 MB). YouTube downloads are resolved on-device with yt-dlp and may stop working when YouTube changes; the engine updates itself and retries once. Encrypted HLS (#EXT-X-KEY), blob URLs, DRM-protected streams, and subscription walls are not supported and will never be bypassed. Only download content you own or are authorized to save.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

/**
 * Quality picker for extractor-based videos (YouTube). Scrolls horizontally so it fits
 * narrow phones and the bottom sheet without wrapping.
 */
@Composable
fun VideoQualityChips(
    selected: VideoQuality,
    onSelect: (VideoQuality) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        VideoQuality.entries.forEach { quality ->
            FilterChip(
                selected = quality == selected,
                onClick = { onSelect(quality) },
                label = { Text(quality.label) },
                modifier = Modifier.testTag("video_quality_${quality.name.lowercase()}")
            )
        }
    }
}
