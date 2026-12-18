package com.datecloak.app.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.datecloak.app.ui.AppViewModel
import com.datecloak.engine.model.FileKind

/** A small image/video thumbnail loaded through the Shizuku UserService. */
@Composable
fun Thumbnail(
    vm: AppViewModel,
    path: String,
    modifier: Modifier = Modifier,
    fallbackIcon: ImageVector = Icons.AutoMirrored.Filled.InsertDriveFile,
    loadImage: Boolean = true,
    maxSize: Int = 256,
) {
    var bitmap by remember(path, loadImage) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(path, loadImage) {
        bitmap = if (loadImage) vm.thumbnail(path, maxSize) else null
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        val img = bitmap
        if (img != null) {
            Image(
                bitmap = img,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                imageVector = fallbackIcon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

val FileKind.thumbnailLoadable: Boolean
    get() = this == FileKind.IMAGE || this == FileKind.RAW || this == FileKind.VIDEO
