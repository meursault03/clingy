package app.clingy.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.action.actionParametersOf
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextDecoration
import androidx.glance.text.TextStyle
import app.clingy.R
import app.clingy.data.WidgetItem
import app.clingy.data.WidgetSnapshot
import app.clingy.data.WidgetSnapshotStore
import app.clingy.schedule.Participant
import java.time.Instant
import java.time.format.DateTimeFormatter

class TodayWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TodayWidget()
}

class TodayWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val snapshot = WidgetSnapshotStore.readSnapshot(context)
        provideContent {
            TodayWidgetContent(context, snapshot)
        }
    }
}

@Composable
private fun TodayWidgetContent(context: Context, snapshot: WidgetSnapshot) {
    val size = LocalSize.current
    val compact = size.width < 200.dp && size.height < 145.dp
    val openToday = actionStartActivity(openAppIntent(context, TAB_TODAY))
    val openNewActivity = actionStartActivity(openNewActivityIntent(context))

    if (!snapshot.authorized) {
        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .appWidgetBackground()
                .background(WidgetColors.surface)
                .cornerRadius(24.dp)
                .padding(16.dp)
                .clickable(openToday),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = context.getString(R.string.app_name),
                style = TextStyle(color = WidgetColors.onSurface, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            )
            Spacer(GlanceModifier.height(4.dp))
            Text(
                text = context.getString(R.string.widget_sign_in_today),
                style = TextStyle(color = WidgetColors.onSurfaceSecondary, fontSize = 13.sp)
            )
        }
        return
    }

    val nowMs = System.currentTimeMillis()
    val today = Instant.ofEpochMilli(nowMs).atZone(snapshot.zoneId).toLocalDate()
    val dateLabel = today.format(DateTimeFormatter.ofPattern("EEE, MMM d"))
    val shortDateLabel = today.format(DateTimeFormatter.ofPattern("MMM d"))
    val items = snapshot.itemsOn(today)
    val openCount = items.count { !it.completed }
    val stale = staleCaption(context, snapshot.updatedAtMs, nowMs, snapshot.offline, snapshot.zoneId)

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .appWidgetBackground()
            .background(WidgetColors.surface)
            .cornerRadius(24.dp)
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        if (compact) {
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = GlanceModifier
                        .defaultWeight()
                        .clickable(openToday)
                ) {
                    Text(
                        text = context.getString(R.string.today),
                        style = TextStyle(color = WidgetColors.onSurface, fontSize = 16.sp, fontWeight = FontWeight.Bold),
                        maxLines = 1
                    )
                    Text(
                        text = shortDateLabel,
                        style = TextStyle(color = WidgetColors.onSurfaceSecondary, fontSize = 11.sp),
                        maxLines = 1
                    )
                }
                Spacer(GlanceModifier.width(6.dp))
                AddActivityButton(context, size = 32.dp, iconSize = 16.dp, onClick = openNewActivity)
            }
            Spacer(GlanceModifier.height(8.dp))

            val next = items.firstOrNull { !it.completed }
            if (items.isEmpty()) {
                CompactDuoMessage(
                    message = context.getString(R.string.empty),
                    openToday = openToday,
                    modifier = GlanceModifier.defaultWeight()
                )
            } else if (next == null) {
                CompactDuoMessage(
                    message = context.getString(R.string.widget_all_done),
                    openToday = openToday,
                    modifier = GlanceModifier.defaultWeight()
                )
            } else {
                CompactNextItem(context, next, snapshot, openToday, GlanceModifier.defaultWeight())
            }
        } else {
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = GlanceModifier
                        .defaultWeight()
                        .clickable(openToday)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = context.getString(R.string.today),
                            style = TextStyle(
                                color = WidgetColors.onSurface,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            maxLines = 1
                        )
                        if (items.isNotEmpty()) {
                            Spacer(GlanceModifier.width(8.dp))
                            val allDone = openCount == 0
                            val badgeText = if (allDone) {
                                context.getString(R.string.widget_done_badge)
                            } else {
                                context.resources.getQuantityString(R.plurals.widget_left_count, openCount, openCount)
                            }
                            Box(
                                modifier = GlanceModifier
                                    .background(if (allDone) WidgetColors.togetherSurface else WidgetColors.pillSurface)
                                    .cornerRadius(12.dp)
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = badgeText,
                                    style = TextStyle(
                                        color = if (allDone) WidgetColors.onTogether else WidgetColors.onSurfaceSecondary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    ),
                                    maxLines = 1
                                )
                            }
                        }
                    }
                    Text(
                        text = dateLabel,
                        style = TextStyle(color = WidgetColors.onSurfaceSecondary, fontSize = 12.sp),
                        maxLines = 1
                    )
                }
                Spacer(GlanceModifier.width(8.dp))
                RefreshButton(context)
                Spacer(GlanceModifier.width(6.dp))
                AddActivityButton(context, size = 38.dp, iconSize = 19.dp, onClick = openNewActivity)
            }
            Spacer(GlanceModifier.height(10.dp))

            if (items.isEmpty()) {
                Column(
                    modifier = GlanceModifier
                        .fillMaxWidth()
                        .defaultWeight()
                        .clickable(openToday),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Image(
                        provider = ImageProvider(R.drawable.hug_duo),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = GlanceModifier.size(64.dp)
                    )
                    Spacer(GlanceModifier.height(6.dp))
                    Text(
                        text = context.getString(R.string.empty),
                        style = TextStyle(color = WidgetColors.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Bold),
                        maxLines = 1
                    )
                    Spacer(GlanceModifier.height(2.dp))
                    Text(
                        text = context.getString(R.string.widget_tap_to_add),
                        style = TextStyle(color = WidgetColors.onSurfaceSecondary, fontSize = 12.sp),
                        maxLines = 1
                    )
                }
            } else {
                val lastKey = items.last().stableKey
                LazyColumn(
                    modifier = GlanceModifier
                        .fillMaxWidth()
                        .defaultWeight()
                ) {
                    items(items, itemId = { stableItemId(it.stableKey) }) { item ->
                        ExpandedItemRow(
                            context = context,
                            item = item,
                            snapshot = snapshot,
                            isLast = item.stableKey == lastKey,
                            openToday = openToday
                        )
                    }
                }
            }
        }

        if (stale != null) {
            Spacer(GlanceModifier.height(4.dp))
            Text(
                text = stale,
                style = TextStyle(color = WidgetColors.onSurfaceSecondary, fontSize = 10.sp),
                maxLines = 1
            )
        }
    }
}

@Composable
private fun RefreshButton(context: Context) {
    val refreshDesc = context.getString(R.string.refresh)
    Box(
        modifier = GlanceModifier
            .size(38.dp)
            .background(WidgetColors.pillSurface)
            .cornerRadius(19.dp)
            .clickable(actionRunCallback<RefreshWidgetsAction>())
            .semantics { contentDescription = refreshDesc },
        contentAlignment = Alignment.Center
    ) {
        Image(
            provider = ImageProvider(R.drawable.ic_widget_refresh),
            contentDescription = null,
            colorFilter = ColorFilter.tint(WidgetColors.onSurfaceSecondary),
            modifier = GlanceModifier.size(18.dp)
        )
    }
}

@Composable
private fun AddActivityButton(
    context: Context,
    size: androidx.compose.ui.unit.Dp,
    iconSize: androidx.compose.ui.unit.Dp,
    onClick: androidx.glance.action.Action
) {
    val addDesc = context.getString(R.string.add_activity)
    Box(
        modifier = GlanceModifier
            .size(size)
            .background(WidgetColors.actionFill)
            .cornerRadius(size / 2)
            .clickable(onClick)
            .semantics { contentDescription = addDesc },
        contentAlignment = Alignment.Center
    ) {
        Image(
            provider = ImageProvider(R.drawable.ic_widget_add),
            contentDescription = null,
            colorFilter = ColorFilter.tint(WidgetColors.onAction),
            modifier = GlanceModifier.size(iconSize)
        )
    }
}

@Composable
private fun CompactDuoMessage(
    message: String,
    openToday: androidx.glance.action.Action,
    modifier: GlanceModifier = GlanceModifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clickable(openToday),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Image(
            provider = ImageProvider(R.drawable.hug_duo),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = GlanceModifier.size(42.dp)
        )
        Spacer(GlanceModifier.height(4.dp))
        Text(
            text = message,
            style = TextStyle(color = WidgetColors.onSurface, fontSize = 12.sp, fontWeight = FontWeight.Bold),
            maxLines = 2
        )
    }
}

@Composable
private fun CompactNextItem(
    context: Context,
    item: WidgetItem,
    snapshot: WidgetSnapshot,
    openToday: androidx.glance.action.Action,
    modifier: GlanceModifier = GlanceModifier
) {
    val together = item.participant == Participant.TOGETHER
    val bg = if (together) WidgetColors.togetherSurface else WidgetColors.surface
    val fg = if (together) WidgetColors.onTogether else WidgetColors.onSurface
    val sub = if (together) WidgetColors.onTogetherSecondary else WidgetColors.onSurfaceSecondary
    val time = formatWidgetTime(item.start)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(bg)
            .cornerRadius(16.dp)
            .padding(
                start = if (together) 10.dp else 0.dp,
                end = if (item.editable) 0.dp else if (together) 10.dp else 0.dp,
                top = if (together) 6.dp else 2.dp,
                bottom = if (together) 6.dp else 2.dp
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = GlanceModifier
                .defaultWeight()
                .clickable(openToday)
        ) {
            if (time.isNotEmpty()) {
                Text(
                    text = time,
                    style = TextStyle(color = sub, fontSize = 11.sp, fontWeight = FontWeight.Bold),
                    maxLines = 1
                )
            }
            Text(
                text = item.title,
                style = TextStyle(color = fg, fontSize = 13.sp, fontWeight = FontWeight.Bold),
                maxLines = 2
            )
            Text(
                text = itemMetaLabel(context, item, snapshot),
                style = TextStyle(color = sub, fontSize = 11.sp),
                maxLines = 1
            )
        }
        if (item.editable) {
            CheckToggleButton(context = context, item = item, together = together)
        }
    }
}

@Composable
private fun ExpandedItemRow(
    context: Context,
    item: WidgetItem,
    snapshot: WidgetSnapshot,
    isLast: Boolean,
    openToday: androidx.glance.action.Action
) {
    val together = item.participant == Participant.TOGETHER
    val fg = when {
        together && item.completed -> WidgetColors.completedOnTogether
        together -> WidgetColors.onTogether
        item.completed -> WidgetColors.completedOnSurface
        else -> WidgetColors.onSurface
    }
    val sub = when {
        together && item.completed -> WidgetColors.completedOnTogether
        together -> WidgetColors.onTogetherSecondary
        item.completed -> WidgetColors.completedOnSurface
        else -> WidgetColors.onSurfaceSecondary
    }
    val time = formatWidgetTime(item.start)

    Column(modifier = GlanceModifier.fillMaxWidth()) {
        Row(
            modifier = GlanceModifier
                .fillMaxWidth()
                .background(if (together) WidgetColors.togetherSurface else WidgetColors.surface)
                .cornerRadius(if (together) 16.dp else 0.dp)
                .padding(
                    start = if (together) 12.dp else 6.dp,
                    end = 4.dp,
                    top = 6.dp,
                    bottom = 6.dp
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = GlanceModifier
                    .defaultWeight()
                    .clickable(openToday),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (time.isNotEmpty()) {
                    Text(
                        text = time,
                        style = TextStyle(color = fg, fontSize = 12.sp, fontWeight = FontWeight.Bold),
                        maxLines = 1,
                        modifier = GlanceModifier.width(46.dp)
                    )
                }
                Column(modifier = GlanceModifier.defaultWeight()) {
                    Text(
                        text = item.title,
                        style = TextStyle(
                            color = fg,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            textDecoration = if (item.completed) TextDecoration.LineThrough else TextDecoration.None
                        ),
                        maxLines = 1
                    )
                    Text(
                        text = itemMetaLabel(context, item, snapshot),
                        style = TextStyle(color = sub, fontSize = 11.sp),
                        maxLines = 1
                    )
                }
            }
            if (item.editable) {
                CheckToggleButton(context = context, item = item, together = together)
            }
        }
        if (together) {
            if (!isLast) Spacer(GlanceModifier.height(6.dp))
        } else if (!isLast) {
            Box(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp)
                    .height(1.dp)
                    .background(WidgetColors.divider)
            ) {}
        }
    }
}

@Composable
private fun CheckToggleButton(
    context: Context,
    item: WidgetItem,
    together: Boolean
) {
    val toggleDesc = context.getString(
        if (item.completed) R.string.reopen else R.string.complete,
        item.title
    )
    val strokeColor = if (together) WidgetColors.onTogether else WidgetColors.onSurface
    val fillColor = when {
        together && item.completed -> WidgetColors.completedOnTogether
        together -> WidgetColors.onTogether
        item.completed -> WidgetColors.completedOnSurface
        else -> WidgetColors.onSurface
    }
    val glyphColor = if (together) WidgetColors.checkGlyphOnTogether else WidgetColors.checkGlyphOnSurface

    Box(
        modifier = GlanceModifier
            .size(48.dp)
            .cornerRadius(24.dp)
            .clickable(
                actionRunCallback<ToggleWidgetActivityAction>(
                    actionParametersOf(
                        ACTIVITY_ID_KEY to item.id.toString(),
                        ORIGINAL_DATE_KEY to (item.originalDate?.toString().orEmpty()),
                        IS_RECURRING_KEY to item.isRecurring,
                        TARGET_DONE_KEY to !item.completed
                    )
                )
            )
            .semantics { contentDescription = toggleDesc },
        contentAlignment = Alignment.Center
    ) {
        if (item.completed) {
            Box(
                modifier = GlanceModifier.size(22.dp),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    provider = ImageProvider(R.drawable.ic_widget_circle_fill),
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(fillColor),
                    modifier = GlanceModifier.size(22.dp)
                )
                Image(
                    provider = ImageProvider(R.drawable.ic_widget_checkmark),
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(glyphColor),
                    modifier = GlanceModifier.size(13.dp)
                )
            }
        } else {
            Image(
                provider = ImageProvider(R.drawable.ic_widget_check_ring),
                contentDescription = null,
                colorFilter = ColorFilter.tint(strokeColor),
                modifier = GlanceModifier.size(22.dp)
            )
        }
    }
}

private fun itemMetaLabel(context: Context, item: WidgetItem, snapshot: WidgetSnapshot): String {
    val owner = participantLabel(context, item.participant, snapshot.names)
    return if (item.isRecurring) "$owner · ${context.getString(R.string.widget_repeating)}" else owner
}

internal fun stableItemId(key: String): Long {
    var hash = -3750763034362895579L // FNV-1a 64-bit offset basis
    for (ch in key) {
        hash = hash xor ch.code.toLong()
        hash *= 1099511628211L
    }
    // Glance reserves IDs through Long.MIN_VALUE / 2 for generated list items.
    return hash and Long.MAX_VALUE
}
