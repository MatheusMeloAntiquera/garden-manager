package com.matheusantiquera.gardenmanager.feature.maintenance

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import com.matheusantiquera.gardenmanager.R
import com.matheusantiquera.gardenmanager.core.designsystem.GardenTheme
import com.matheusantiquera.gardenmanager.data.maintenance.MaintenanceLog
import com.matheusantiquera.gardenmanager.data.maintenance.MaintenancePlant
import com.matheusantiquera.gardenmanager.data.maintenance.MaintenanceSchedule

/** Título do agendamento nas telas: o nome dado pelo usuário ou, sem nome, o tipo. */
val MaintenanceSchedule.title: String get() = name ?: typeName

/** Título da execução nas telas: o nome dado pelo usuário ou, sem nome, o tipo. */
val MaintenanceLog.title: String get() = name ?: typeName

/** "Monstrinha", "Monstrinha e Jiboia" ou "Monstrinha +2": as plantas de uma manutenção numa linha curta. */
@Composable
fun plantsText(plants: List<MaintenancePlant>): String = when (plants.size) {
    0 -> ""
    1 -> plants[0].name
    2 -> stringResource(R.string.maintenance_plants_two, plants[0].name, plants[1].name)
    else -> stringResource(R.string.maintenance_plants_more, plants[0].name, plants.size - 1)
}

/** "com Jiboia +1": as outras plantas da manutenção, no detalhe da planta [plantId]; nulo se ela for a única. */
@Composable
fun otherPlantsText(plants: List<MaintenancePlant>, plantId: String): String? {
    val others = plants.filterNot { it.id == plantId }
    return if (others.isEmpty()) null else stringResource(R.string.maintenance_plants_with, plantsText(others))
}

/** "Venceu há 2 dias", "Amanhã, 08:00", "Sex, 03/10": o prazo como a Agenda o descreve. */
@Composable
fun agendaDueText(due: AgendaDue): String = when (due) {
    is AgendaDue.Overdue -> when (due.daysAgo) {
        0L -> stringResource(R.string.maintenance_due_overdue_today, formatTime(due.dueAt.toLocalTime()))
        1L -> stringResource(R.string.maintenance_due_overdue_yesterday)
        else -> pluralStringResource(R.plurals.maintenance_due_overdue_days, due.daysAgo.toInt(), due.daysAgo.toInt())
    }
    is AgendaDue.Upcoming -> when (due.daysAhead) {
        0L -> stringResource(R.string.maintenance_due_today, formatTime(due.dueAt.toLocalTime()))
        1L -> stringResource(R.string.maintenance_due_tomorrow, formatTime(due.dueAt.toLocalTime()))
        else -> formatWeekdayDate(due.dueAt)
    }
}

/**
 * Linha de prazo do agendamento na Agenda e na sheet de ações. Com nome, o tipo vai na frente ("Adubação · Amanhã, 08:00"), em
 * cor neutra; o prazo fica na cor de [agendaDueColor], aplicada pelo Text de quem chama.
 */
@Composable
fun scheduleDueLine(schedule: MaintenanceSchedule, due: AgendaDue): AnnotatedString {
    val dueText = agendaDueText(due)
    if (schedule.name == null) return AnnotatedString(dueText)
    val typeColor = MaterialTheme.colorScheme.onSurfaceVariant
    return buildAnnotatedString {
        withStyle(SpanStyle(color = typeColor)) { append("${schedule.typeName} · ") }
        append(dueText)
    }
}

/** "Adubação · 22/09/2026 08:40" com nome; sem nome, só a data (o tipo já é o título). */
fun logDateLine(log: MaintenanceLog): String {
    val performedAt = formatPerformedAt(log.performedAt)
    return if (log.name == null) performedAt else "${log.typeName} · $performedAt"
}

/** Vermelho para atrasada, âmbar para o que vence em até 7 dias e neutro para o resto. */
@Composable
fun agendaDueColor(due: AgendaDue): Color = when (due.group) {
    AgendaGroup.Overdue -> MaterialTheme.colorScheme.error
    AgendaGroup.ThisWeek -> GardenTheme.colors.pending
    AgendaGroup.Later -> MaterialTheme.colorScheme.onSurfaceVariant
}

/** "Feita em 22/09/2026 08:40", com "· a partir de agendamento" quando a execução nasceu de um. */
@Composable
fun logSubtitle(log: MaintenanceLog): String {
    val performedAt = formatPerformedAt(log.performedAt)
    return stringResource(
        if (log.fromSchedule) R.string.maintenance_log_subtitle_from_schedule else R.string.maintenance_log_subtitle,
        performedAt,
    )
}
