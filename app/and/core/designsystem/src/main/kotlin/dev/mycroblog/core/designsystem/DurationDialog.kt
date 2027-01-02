package dev.mycroblog.core.designsystem

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

/** The units in which a person enters a length of time. */
enum class DurationUnit(val minutes: Int, @param:StringRes internal val label: Int) {
    MINUTES(1, R.string.duration_minutes),
    HOURS(60, R.string.duration_hours),
    DAYS(24 * 60, R.string.duration_days),
    ;

    companion object {
        /** The largest unit that says [minutes] exactly. */
        fun of(minutes: Int): DurationUnit = entries.last { minutes % it.minutes == 0 }
    }
}

/** The minutes of the typed [count] of [unit], or null when that is no time within [range]. */
fun enteredMinutes(count: String, unit: DurationUnit, range: IntRange): Int? =
    count.toIntOrNull()?.let { it.toLong() * unit.minutes }?.takeIf { it in range.first..range.last }?.toInt()

/**
 * Asks for any length of time within [range], in minutes, starting from [minutes]. [name] says one in words. What is
 * [taken] cannot be chosen again.
 */
@Composable
fun DurationDialog(
    title: String,
    minutes: Int,
    range: IntRange,
    name: @Composable (Int) -> String,
    onConfirm: (Int) -> Unit,
    onDismiss: () -> Unit,
    taken: List<Int> = emptyList(),
) {
    var unit by rememberSaveable { mutableStateOf(DurationUnit.of(minutes)) }
    var count by rememberSaveable { mutableStateOf((minutes / unit.minutes).toString()) }
    val entered = enteredMinutes(count, unit, range)
    val repeated = entered != null && entered in taken
    val confirm = { if (entered != null && !repeated) onConfirm(entered) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                OutlinedTextField(
                    count,
                    { value -> count = value.filter(Char::isDigit).take(MAX_DIGITS) },
                    Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.duration_count)) },
                    // A field that is still empty is unfinished, not wrong.
                    isError = count.isNotEmpty() && (entered == null || repeated),
                    supportingText = {
                        Text(
                            if (repeated) {
                                stringResource(R.string.duration_taken)
                            } else {
                                stringResource(R.string.duration_range, name(range.first), name(range.last))
                            },
                        )
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { confirm() }),
                )
                // One below the other: the words have room at every text size.
                Column(Modifier.selectableGroup()) {
                    DurationUnit.entries.forEach { option ->
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .selectable(unit == option, role = Role.RadioButton) { unit = option },
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(unit == option, null)
                            Text(stringResource(option.label), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(confirm, enabled = entered != null && !repeated) { Text(stringResource(android.R.string.ok)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

/** More than any limit in minutes has, and few enough to stay a number. */
private const val MAX_DIGITS = 6
