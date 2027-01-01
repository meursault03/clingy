package app.clingy.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import app.clingy.R
import app.clingy.data.WidgetSnapshot
import app.clingy.data.WidgetSnapshotStore
import app.clingy.relationship.daysTogether
import java.time.Clock
import java.time.Instant

class UsWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = UsWidget()
}

class UsWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Responsive(
        setOf(
            DpSize(140.dp, 110.dp),
            DpSize(240.dp, 150.dp)
        )
    )

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val snapshot = WidgetSnapshotStore.readSnapshot(context)
        provideContent {
            UsWidgetContent(context, snapshot)
        }
    }
}

@Composable
private fun UsWidgetContent(context: Context, snapshot: WidgetSnapshot) {
    val size = LocalSize.current
    val expanded = size.width >= 220.dp
    val openUs = actionStartActivity(openAppIntent(context, TAB_US))

    if (!snapshot.authorized) {
        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .appWidgetBackground()
                .background(WidgetColors.surface)
                .cornerRadius(24.dp)
                .padding(16.dp)
                .clickable(openUs),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = context.getString(R.string.us),
                style = TextStyle(color = WidgetColors.onSurface, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            )
            Spacer(GlanceModifier.height(4.dp))
            Text(
                text = context.getString(R.string.widget_sign_in_us),
                style = TextStyle(color = WidgetColors.onSurfaceSecondary, fontSize = 13.sp)
            )
        }
        return
    }

    val nowMs = System.currentTimeMillis()
    val fixedClock = Clock.fixed(Instant.ofEpochMilli(nowMs), snapshot.zoneId)
    val days = snapshot.homeSpace().daysTogether(fixedClock)
    val stale = staleCaption(context, snapshot.updatedAtMs, nowMs, snapshot.offline, snapshot.zoneId)
    val coupleLabel = listOfNotNull(snapshot.names.self, snapshot.names.partner)
        .takeIf { it.isNotEmpty() }
        ?.joinToString(" & ")

    Row(
        modifier = GlanceModifier
            .fillMaxSize()
            .appWidgetBackground()
            .background(WidgetColors.togetherSurface)
            .cornerRadius(24.dp)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = GlanceModifier.defaultWeight()) {
            Column(
                modifier = GlanceModifier
                    .clickable(openUs)
            ) {
                if (days == null) {
                    Text(
                        text = context.getString(R.string.set_our_date),
                        style = TextStyle(
                            color = WidgetColors.onTogether,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                    )
                } else {
                    Text(
                        text = days.toString(),
                        style = TextStyle(
                            color = WidgetColors.onTogether,
                            fontSize = if (expanded) 40.sp else 34.sp,
                            fontWeight = FontWeight.Bold
                        )
                    )
                    Text(
                        text = context.getString(R.string.days_together),
                        style = TextStyle(
                            color = WidgetColors.onTogetherSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    )
                }
                if (expanded && !coupleLabel.isNullOrBlank()) {
                    Spacer(GlanceModifier.height(4.dp))
                    Text(
                        text = coupleLabel,
                        style = TextStyle(color = WidgetColors.onTogether, fontSize = 12.sp),
                        maxLines = 1
                    )
                }
                if (stale != null) {
                    Spacer(GlanceModifier.height(4.dp))
                    Text(
                        text = stale,
                        style = TextStyle(color = WidgetColors.onTogetherSecondary, fontSize = 10.sp)
                    )
                }
            }
            if (expanded) {
                Spacer(GlanceModifier.height(4.dp))
                Text(
                    text = context.getString(R.string.refresh),
                    style = TextStyle(
                        color = WidgetColors.onTogether,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    modifier = GlanceModifier
                        .padding(vertical = 2.dp)
                        .clickable(actionRunCallback<RefreshWidgetsAction>())
                )
            }
        }
        if (expanded) {
            Spacer(GlanceModifier.width(8.dp))
            Image(
                provider = ImageProvider(R.drawable.hug_duo),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = GlanceModifier.size(96.dp).clickable(openUs)
            )
        }
    }
}
