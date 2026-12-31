package app.clingy.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalSize
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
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
    override val sizeMode: SizeMode = SizeMode.Responsive(
        setOf(
            DpSize(140.dp, 110.dp),
            DpSize(240.dp, 170.dp)
        )
    )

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
    val compact = size.width < 220.dp || size.height < 150.dp
    val openToday = actionStartActivity(openAppIntent(context, TAB_TODAY))

    if (!snapshot.authorized) {
        Column(
            modifier = GlanceModifier
                .fillMaxSize()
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
    val items = snapshot.itemsOn(today)
    val stale = staleCaption(context, snapshot.updatedAtMs, nowMs, snapshot.offline, snapshot.zoneId)

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(WidgetColors.surface)
            .cornerRadius(24.dp)
            .padding(14.dp)
            .clickable(openToday)
    ) {
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = context.getString(R.string.today),
                style = TextStyle(color = WidgetColors.onSurface, fontSize = 17.sp, fontWeight = FontWeight.Bold),
                modifier = GlanceModifier.defaultWeight()
            )
            if (compact) {
                Text(
                    text = dateLabel,
                    style = TextStyle(color = WidgetColors.onSurfaceSecondary, fontSize = 11.sp)
                )
            } else {
                Text(
                    text = dateLabel,
                    style = TextStyle(color = WidgetColors.onSurfaceSecondary, fontSize = 12.sp)
                )
                Spacer(GlanceModifier.width(8.dp))
                Text(
                    text = context.getString(R.string.refresh),
                    style = TextStyle(color = WidgetColors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold),
                    modifier = GlanceModifier
                        .padding(horizontal = 6.dp, vertical = 4.dp)
                        .clickable(actionRunCallback<RefreshWidgetsAction>())
                )
            }
        }
        Spacer(GlanceModifier.height(6.dp))

        if (compact) {
            val next = items.firstOrNull { !it.completed }
            if (items.isEmpty()) {
                Text(
                    text = context.getString(R.string.empty),
                    style = TextStyle(color = WidgetColors.onSurfaceSecondary, fontSize = 13.sp)
                )
            } else if (next == null) {
                Text(
                    text = context.getString(R.string.widget_all_done),
                    style = TextStyle(color = WidgetColors.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                )
            } else {
                CompactNextItem(context, next, snapshot)
            }
        } else {
            if (items.isEmpty()) {
                Box(
                    modifier = GlanceModifier.fillMaxWidth().defaultWeight(),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Text(
                        text = context.getString(R.string.empty),
                        style = TextStyle(color = WidgetColors.onSurfaceSecondary, fontSize = 13.sp)
                    )
                }
            } else {
                Column(modifier = GlanceModifier.fillMaxWidth().defaultWeight()) {
                    items.take(4).forEachIndexed { index, item ->
                        if (index > 0) Spacer(GlanceModifier.height(4.dp))
                        ExpandedItemRow(context, item, snapshot)
                    }
                }
            }
        }

        if (stale != null) {
            Spacer(GlanceModifier.height(4.dp))
            Text(
                text = stale,
                style = TextStyle(color = WidgetColors.onSurfaceSecondary, fontSize = 10.sp)
            )
        }
    }
}

@Composable
private fun CompactNextItem(context: Context, item: WidgetItem, snapshot: WidgetSnapshot) {
    val together = item.participant == Participant.TOGETHER
    val bg = if (together) WidgetColors.togetherSurface else WidgetColors.surface
    val fg = if (together) WidgetColors.onTogether else WidgetColors.onSurface
    val sub = if (together) WidgetColors.onTogetherSecondary else WidgetColors.onSurfaceSecondary
    val time = formatWidgetTime(item.start)

    Column(
        modifier = GlanceModifier
            .fillMaxWidth()
            .background(bg)
            .cornerRadius(14.dp)
            .padding(horizontal = if (together) 10.dp else 0.dp, vertical = if (together) 8.dp else 2.dp)
    ) {
        if (time.isNotEmpty()) {
            Text(
                text = time,
                style = TextStyle(color = sub, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            )
        }
        Text(
            text = item.title,
            style = TextStyle(color = fg, fontSize = 14.sp, fontWeight = FontWeight.Bold),
            maxLines = 2
        )
        Text(
            text = participantLabel(context, item.participant, snapshot.names),
            style = TextStyle(color = sub, fontSize = 11.sp),
            maxLines = 1
        )
    }
}

@Composable
private fun ExpandedItemRow(context: Context, item: WidgetItem, snapshot: WidgetSnapshot) {
    val together = item.participant == Participant.TOGETHER
    val bg = if (together) WidgetColors.togetherSurface else WidgetColors.surface
    val fg = if (together) WidgetColors.onTogether else WidgetColors.onSurface
    val sub = if (together) WidgetColors.onTogetherSecondary else WidgetColors.onSurfaceSecondary
    val time = formatWidgetTime(item.start)
    val toggleDesc = context.getString(
        if (item.completed) R.string.reopen else R.string.complete,
        item.title
    )

    Row(
        modifier = GlanceModifier
            .fillMaxWidth()
            .background(bg)
            .cornerRadius(12.dp)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (time.isNotEmpty()) {
            Text(
                text = time,
                style = TextStyle(color = fg, fontSize = 12.sp, fontWeight = FontWeight.Bold),
                modifier = GlanceModifier.width(44.dp)
            )
        }
        Column(modifier = GlanceModifier.defaultWeight()) {
            Text(
                text = item.title,
                style = TextStyle(
                    color = fg,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    textDecoration = if (item.completed) TextDecoration.LineThrough else TextDecoration.None
                ),
                maxLines = 1
            )
            Text(
                text = participantLabel(context, item.participant, snapshot.names),
                style = TextStyle(color = sub, fontSize = 11.sp),
                maxLines = 1
            )
        }
        if (!item.editable) return@Row
        Spacer(GlanceModifier.width(6.dp))
        Box(
            modifier = GlanceModifier
                .size(32.dp)
                .cornerRadius(16.dp)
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
            Text(
                text = if (item.completed) context.getString(R.string.check_symbol) else "○",
                style = TextStyle(color = fg, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            )
        }
    }
}
