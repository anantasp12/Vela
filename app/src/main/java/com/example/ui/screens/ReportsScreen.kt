package com.example.ui.screens

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.LocalHospital
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.FocusMode
import com.example.data.VelaRepository
import com.example.ui.theme.LocalVelaColors
import com.example.viewmodel.DailyBarPoint
import com.example.viewmodel.SyncState
import com.example.viewmodel.VelaViewModel

@Composable
fun ReportsScreen(
    viewModel: VelaViewModel
) {
    val velaColors = LocalVelaColors.current
    val reportsSync by viewModel.reportsState.collectAsStateWithLifecycle()
    val sessionsSync by viewModel.sessionsState.collectAsStateWithLifecycle()

    val reports = (reportsSync as? SyncState.Ready)?.data ?: emptyList()
    val sessions = ((sessionsSync as? SyncState.Ready)?.data ?: emptyList()).filter { !it.archived }

    val sevenDays = remember(reports) { viewModel.buildLastSevenDays(reports) }
    val todayKey = remember { VelaRepository.todayDateKey() }
    val todayReport = reports.firstOrNull { it.dateKey == todayKey }

    val todayMinutes = todayReport?.focusMinutes ?: 0
    val todaySessions = todayReport?.completedSessions ?: 0
    val todayBlocked = todayReport?.blockedAttempts ?: 0
    val todayEmergency = todayReport?.emergencyOpens ?: 0
    val weekTotalMinutes = sevenDays.sumOf { it.totalMinutes }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Column {
                Text(
                    text = "Usage Reports",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "Real-time stats. Everything starts at zero and updates live.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Today's 4 Real-Time Stat Cards
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MetricCard(
                        title = "Focus Today",
                        value = "${todayMinutes}m",
                        icon = Icons.Filled.Timer,
                        tint = velaColors.studyAccent,
                        modifier = Modifier.weight(1f)
                    )
                    MetricCard(
                        title = "Sessions Done",
                        value = "$todaySessions",
                        icon = Icons.Filled.CheckCircle,
                        tint = velaColors.safeAccent,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MetricCard(
                        title = "Blocked Tries",
                        value = "$todayBlocked",
                        icon = Icons.Filled.Block,
                        tint = velaColors.strictAccent,
                        modifier = Modifier.weight(1f)
                    )
                    MetricCard(
                        title = "Emergency Opens",
                        value = "$todayEmergency",
                        icon = Icons.Filled.LocalHospital,
                        tint = velaColors.workAccent,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // 7-Day Focus Chart
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("Last 7 Days", style = MaterialTheme.typography.titleLarge)
                            Text(
                                text = "${weekTotalMinutes}m total focus time",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            LegendDot("Study", velaColors.studyAccent)
                            LegendDot("Work", velaColors.workAccent)
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                    SevenDayBarChart(
                        points = sevenDays,
                        studyColor = velaColors.studyAccent,
                        workColor = velaColors.workAccent
                    )

                    if (weekTotalMinutes == 0) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "Complete your first Study or Work timer to see your 7-day progress rise here.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Daily Breakdown
        item {
            Text(
                text = "Daily Breakdown",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground
            )
        }

        items(sevenDays.reversed(), key = { it.dateKey }) { day ->
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "${day.dayLabel} (${day.dateKey})",
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            text = "${day.completedSessions} sessions • ${day.blockedAttempts} blocked • ${day.emergencyOpens} emergency",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = "${day.totalMinutes}m",
                        style = MaterialTheme.typography.titleMedium,
                        color = if (day.totalMinutes > 0) velaColors.studyAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        if (sessions.isNotEmpty()) {
            item {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Recent Focus History",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }
            items(sessions.take(8), key = { it.id }) { s ->
                val mode = FocusMode.fromRaw(s.mode)
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(mode.label, style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "${s.dateKey} • ${s.status.replace('_', ' ')}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = "${s.completedMinutes}/${s.plannedMinutes}m",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(12.dp)) }
    }
}

@Composable
private fun MetricCard(
    title: String,
    value: String,
    icon: ImageVector,
    tint: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tint.copy(alpha = 0.35f))
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(tint.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = title, tint = tint, modifier = Modifier.size(18.dp))
            }
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun LegendDot(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SevenDayBarChart(
    points: List<DailyBarPoint>,
    studyColor: Color,
    workColor: Color
) {
    val maxVal = (points.maxOfOrNull { it.totalMinutes } ?: 0).coerceAtLeast(30)
    val trackColor = MaterialTheme.colorScheme.surfaceVariant

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(156.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Bottom
    ) {
        points.forEach { pt ->
            val studyRatio by animateFloatAsState(
                targetValue = (pt.studyMinutes.toFloat() / maxVal.toFloat()).coerceIn(0f, 1f),
                animationSpec = spring(stiffness = Spring.StiffnessLow),
                label = "studyBar_${pt.dateKey}"
            )
            val workRatio by animateFloatAsState(
                targetValue = (pt.workMinutes.toFloat() / maxVal.toFloat()).coerceIn(0f, 1f),
                animationSpec = spring(stiffness = Spring.StiffnessLow),
                label = "workBar_${pt.dateKey}"
            )

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = if (pt.totalMinutes > 0) "${pt.totalMinutes}m" else "0",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(6.dp))
                Canvas(
                    modifier = Modifier
                        .width(20.dp)
                        .height(106.dp)
                ) {
                    val corner = CornerRadius(8.dp.toPx(), 8.dp.toPx())
                    drawRoundRect(
                        color = trackColor,
                        topLeft = Offset.Zero,
                        size = size,
                        cornerRadius = corner
                    )
                    val workH = size.height * workRatio
                    val studyH = size.height * studyRatio
                    if (workH > 0f) {
                        drawRoundRect(
                            color = workColor,
                            topLeft = Offset(0f, size.height - workH),
                            size = Size(size.width, workH),
                            cornerRadius = corner
                        )
                    }
                    if (studyH > 0f) {
                        drawRoundRect(
                            color = studyColor,
                            topLeft = Offset(0f, (size.height - workH - studyH).coerceAtLeast(0f)),
                            size = Size(size.width, studyH),
                            cornerRadius = corner
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = pt.dayLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (pt.dayLabel == "Today") MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = if (pt.dayLabel == "Today") FontWeight.Bold else FontWeight.Normal
                )
            }
        }
    }
}
