package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PendingActions
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.model.BakiCapture
import com.example.ui.theme.LocalExtendedColors
import com.example.util.DateTimeHelper
import com.example.util.ImageModelHelper
import kotlin.math.abs

private fun formatIndianRupees(amount: Int): String {
    val neg = if (amount < 0) "-" else ""
    val digits = abs(amount.toLong()).toString()
    if (digits.length <= 3) return "$neg₹$digits"
    val last3 = digits.takeLast(3)
    val prefix = digits.dropLast(3)
    val sb = StringBuilder()
    var i = prefix.length
    while (i > 0) {
        val start = maxOf(0, i - 2)
        if (sb.isNotEmpty()) sb.insert(0, ',')
        sb.insert(0, prefix.substring(start, i))
        i = start
    }
    return "$neg₹$sb,$last3"
}

enum class BakiCaptureStatusFilter {
    ALL, PENDING, SETTLED
}

@Composable
fun BakiCapturesControlsHeader(
    captures: List<BakiCapture>,
    statusFilter: BakiCaptureStatusFilter,
    onStatusFilterSelected: (BakiCaptureStatusFilter) -> Unit,
    isSyncing: Boolean,
    errorMessage: String?,
    onRetrySync: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ext = LocalExtendedColors.current

    val pendingList = remember(captures) { captures.filter { !it.isSettled } }
    val settledList = remember(captures) { captures.filter { it.isSettled } }
    val pendingAmount = remember(pendingList) { pendingList.sumOf { it.amountRupees } }
    val settledAmount = remember(settledList) { settledList.sumOf { it.amountRupees } }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (isSyncing) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(RoundedCornerShape(99.dp))
                    .testTag("khata_baki_loading_bar")
            )
        }

        if (!errorMessage.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = ext.danger.copy(alpha = 0.08f),
                border = BorderStroke(1.dp, ext.danger.copy(alpha = 0.35f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("khata_baki_error_banner")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = errorMessage,
                        fontSize = 12.sp,
                        color = ext.danger,
                        modifier = Modifier.weight(1f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    TextButton(
                        onClick = onRetrySync,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("khata_baki_retry_button")
                    ) {
                        Text(
                            text = stringResource(R.string.khata_baki_retry),
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }

        if (captures.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, ext.warning.copy(alpha = 0.45f)),
                    modifier = Modifier.weight(1f)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = stringResource(R.string.khata_baki_pending_summary),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = formatIndianRupees(pendingAmount),
                            fontSize = 17.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = ext.warning,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${pendingList.size} ${if (pendingList.size == 1) "capture" else "captures"}",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, ext.positive.copy(alpha = 0.45f)),
                    modifier = Modifier.weight(1f)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = stringResource(R.string.khata_baki_settled_summary),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = formatIndianRupees(settledAmount),
                            fontSize = 17.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = ext.positive,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${settledList.size} ${if (settledList.size == 1) "capture" else "captures"}",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val filters = listOf(
                Triple(
                    BakiCaptureStatusFilter.ALL,
                    stringResource(R.string.khata_baki_filter_all, captures.size),
                    "khata_baki_filter_all"
                ),
                Triple(
                    BakiCaptureStatusFilter.PENDING,
                    stringResource(R.string.khata_baki_filter_pending, pendingList.size),
                    "khata_baki_filter_pending"
                ),
                Triple(
                    BakiCaptureStatusFilter.SETTLED,
                    stringResource(R.string.khata_baki_filter_settled, settledList.size),
                    "khata_baki_filter_settled"
                )
            )
            filters.forEach { (filter, label, tag) ->
                val selected = statusFilter == filter
                FilterChip(
                    selected = selected,
                    onClick = { onStatusFilterSelected(filter) },
                    label = {
                        Text(
                            text = label,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.primary
                    ),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag(tag)
                )
            }
        }
    }
}

@Composable
fun BakiCaptureCard(
    capture: BakiCapture,
    onInspectPhoto: () -> Unit,
    onToggleSettled: () -> Unit,
    onDelete: () -> Unit,
    isDeleting: Boolean = false,
    modifier: Modifier = Modifier
) {
    val ext = LocalExtendedColors.current
    val imageModel = ImageModelHelper.rememberImageModel(capture.imageUrl.takeIf { it.isNotBlank() })

    val dateLabel = remember(capture.createdAt) {
        val dateKey = DateTimeHelper.utcIsoToLocalDateKey(capture.createdAt)
        val timeLabel = DateTimeHelper.utcIsoToLocalTimeLabel(capture.createdAt)
        when {
            dateKey.isNotBlank() && timeLabel.isNotBlank() -> "$dateKey · $timeLabel"
            dateKey.isNotBlank() -> dateKey
            else -> capture.createdAt
        }
    }

    val settledDateLabel = remember(capture.settledAt) {
        val raw = capture.settledAt?.trim().orEmpty()
        if (raw.isBlank()) ""
        else {
            val d = DateTimeHelper.utcIsoToLocalDateKey(raw)
            val t = DateTimeHelper.utcIsoToLocalTimeLabel(raw)
            if (t.isNotBlank()) "$d · $t" else d
        }
    }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = 1.dp,
            color = if (capture.isSettled) {
                ext.positive.copy(alpha = 0.35f)
            } else {
                MaterialTheme.colorScheme.outline
            }
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("baki_capture_card_${capture.id}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top
            ) {
                // Full uncropped Cloudinary capture preview (ContentScale.Fit) with tap-to-zoom
                Box(
                    modifier = Modifier
                        .size(92.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .clickable(enabled = imageModel != null) { onInspectPhoto() }
                        .testTag("baki_capture_image_${capture.id}"),
                    contentAlignment = Alignment.Center
                ) {
                    if (imageModel != null) {
                        AsyncImage(
                            model = imageModel,
                            contentDescription = stringResource(
                                R.string.khata_baki_zoom_desc,
                                capture.customerName
                            ),
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.65f),
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(4.dp)
                                .size(22.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.ZoomIn,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.surface,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }
                    } else {
                        Icon(
                            imageVector = Icons.Default.CameraAlt,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = capture.customerName.ifBlank { "Customer" },
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = formatIndianRupees(capture.amountRupees),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = if (capture.isSettled) ext.positive else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.testTag("baki_capture_amount_${capture.id}")
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(99.dp),
                            color = if (capture.isSettled) {
                                ext.positive.copy(alpha = 0.14f)
                            } else {
                                ext.warning.copy(alpha = 0.14f)
                            }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = if (capture.isSettled) Icons.Default.CheckCircle else Icons.Default.PendingActions,
                                    contentDescription = null,
                                    tint = if (capture.isSettled) ext.positive else ext.warning,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = stringResource(
                                        if (capture.isSettled) R.string.khata_baki_status_settled
                                        else R.string.khata_baki_status_pending
                                    ),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (capture.isSettled) ext.positive else ext.warning
                                )
                            }
                        }

                        if (dateLabel.isNotBlank()) {
                            Text(
                                text = dateLabel,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    if (capture.note.isNotBlank()) {
                        Text(
                            text = capture.note,
                            fontSize = 12.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (capture.isSettled && settledDateLabel.isNotBlank()) {
                        Text(
                            text = "Settled: $settledDateLabel",
                            fontSize = 11.sp,
                            color = ext.positive
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = onInspectPhoto,
                    enabled = imageModel != null && !isDeleting,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("baki_capture_view_photo_${capture.id}")
                ) {
                    Icon(Icons.Default.ZoomIn, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("View Photo", fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }

                OutlinedButton(
                    onClick = onToggleSettled,
                    enabled = !isDeleting,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    border = BorderStroke(
                        1.dp,
                        if (capture.isSettled) MaterialTheme.colorScheme.outline else ext.positive.copy(alpha = 0.6f)
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("baki_capture_settle_${capture.id}")
                ) {
                    Icon(
                        imageVector = if (capture.isSettled) Icons.Default.Restore else Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = if (capture.isSettled) MaterialTheme.colorScheme.onSurfaceVariant else ext.positive,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(
                            if (capture.isSettled) R.string.khata_baki_reopen
                            else R.string.khata_baki_mark_settled
                        ),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (capture.isSettled) MaterialTheme.colorScheme.onSurface else ext.positive,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = ext.danger.copy(alpha = 0.08f),
                    border = BorderStroke(1.dp, ext.danger.copy(alpha = 0.45f)),
                    modifier = Modifier.size(48.dp)
                ) {
                    IconButton(
                        onClick = onDelete,
                        enabled = !isDeleting,
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("baki_capture_delete_${capture.id}")
                    ) {
                        if (isDeleting) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = ext.danger,
                                modifier = Modifier.size(18.dp)
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = stringResource(
                                    R.string.khata_baki_delete_desc,
                                    capture.customerName.ifBlank { "Customer" }
                                ),
                                tint = ext.danger,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun BakiCapturesEmptyState(
    hasAnyCaptures: Boolean,
    isSyncing: Boolean,
    onFetchNow: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = modifier
            .fillMaxWidth()
            .testTag("khata_baki_empty_state")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.CameraAlt,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp)
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = stringResource(
                    if (hasAnyCaptures) R.string.khata_baki_filtered_empty_title
                    else R.string.khata_baki_empty_title
                ),
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.khata_baki_empty_subtitle),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            if (!hasAnyCaptures) {
                Spacer(modifier = Modifier.height(14.dp))
                Button(
                    onClick = onFetchNow,
                    enabled = !isSyncing,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("khata_baki_empty_fetch_button")
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(
                            if (isSyncing) R.string.khata_baki_syncing else R.string.khata_baki_fetch_now
                        ),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}
