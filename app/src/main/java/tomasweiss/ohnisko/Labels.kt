package tomasweiss.ohnisko

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt

/** The colours that Centrum knows and their names, by [Label.color]. */
private val COLORS = listOf(
    Color(0xFF335EA6) to R.string.blue,
    Color(0xFFD90B0B) to R.string.red,
    Color(0xFF74C026) to R.string.green,
    Color(0xFFF3B31D) to R.string.yellow,
    Color(0xFF8F14CC) to R.string.purple,
    Color(0xFF595959) to R.string.grey,
)

val Label.tint get() = (COLORS.getOrNull(color) ?: COLORS[0]).first

/** Puts labels on [mails] and takes them off. A label is ticked when all of them have it. */
@Composable
fun LabelButton(mails: List<Mail>, state: MailState, vm: MailViewModel) {
    var open by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    Box {
        SmallIcon(R.drawable.ic_label_outline, stringResource(R.string.labels)) { open = true }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            state.labels.forEach { label ->
                val on = mails.all { label.id in it.labels }
                DropdownMenuItem(
                    text = { Text(label.name) },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_label), contentDescription = null, tint = label.tint) },
                    trailingIcon = if (on) ({ Icon(painterResource(R.drawable.ic_check), contentDescription = null) }) else null,
                    onClick = {
                        open = false
                        vm.setLabel(mails, label, !on)
                    },
                    modifier = Modifier.semantics { selected = on },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.new_label)) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_add), contentDescription = null) },
                onClick = {
                    open = false
                    adding = true
                },
            )
        }
    }
    if (adding) LabelDialog(null, state.labels, { adding = false }) { name, color -> vm.addLabel(name, color, mails) }
}

/** Adds, changes, sorts and deletes labels. */
@Composable
fun LabelsScreen(labels: List<Label>, vm: MailViewModel, onClose: () -> Unit) {
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Label?>(null) }
    var deleting by remember { mutableStateOf<Label?>(null) }
    Page(stringResource(R.string.labels), onClose) {
        item {
            if (labels.isEmpty()) Text(stringResource(R.string.no_labels), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
            FilledTonalButton(onClick = { adding = true }, modifier = Modifier.padding(top = 12.dp)) { Text(stringResource(R.string.new_label)) }
            Spacer(Modifier.height(16.dp))
            LabelRows(labels, onEdit = { editing = it }, onDelete = { deleting = it }, onMove = vm::moveLabel)
        }
    }
    if (adding) LabelDialog(null, labels, { adding = false }) { name, color -> vm.addLabel(name, color) }
    editing?.let { label -> LabelDialog(label, labels, { editing = null }) { name, color -> vm.changeLabel(label.copy(name = name, color = color)) } }
    deleting?.let { label ->
        Confirm(stringResource(R.string.delete_label_title, label.name), stringResource(R.string.delete_label_about), stringResource(R.string.delete), { deleting = null }) { vm.deleteLabel(label) }
    }
}

/** While one is dragged by its handle, the others make room for it. */
// ponytail: the page doesn't scroll along while dragging, add that if someone has more labels than fit on the screen
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun LabelRows(labels: List<Label>, onEdit: (Label) -> Unit, onDelete: (Label) -> Unit, onMove: (Int, Int) -> Unit) = Column {
    // Changes at once when one is dropped, or it would jump back for a moment. Labels that arrive meanwhile end the drag.
    var order by remember(labels) { mutableStateOf(labels) }
    var dragged by remember(labels) { mutableStateOf<Int?>(null) }
    var distance by remember(labels) { mutableFloatStateOf(0f) }
    var step by remember { mutableIntStateOf(1) }
    val target = dragged?.let { (it + (distance / step).roundToInt()).coerceIn(order.indices) }
    val move = { from: Int, to: Int ->
        dragged = null
        if (from != to) {
            order = order.moved(from, to)
            onMove(from, to)
        }
    }
    order.forEachIndexed { i, label ->
        key(label.id) {
            val from = dragged
            val room by animateFloatAsState(if (from == null || target == null) 0f else if (i in from + 1..target) -1f else if (i in target..<from) 1f else 0f)
            val shapes = ListItemDefaults.segmentedShapes(i, order.size)
            val up = stringResource(R.string.move_up)
            val down = stringResource(R.string.move_down)
            Gap(
                Modifier.zIndex(if (i == from) 1f else 0f).onSizeChanged { step = it.height }
                    // After the drop the rows are already in their new places.
                    .graphicsLayer { translationY = if (dragged == null) 0f else if (i == dragged) distance else room * step },
            ) {
                SegmentedListItem(
                    shapes = shapes,
                    colors = ListItemDefaults.segmentedColors(containerColor = if (i == from) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.surfaceContainer),
                    verticalAlignment = Alignment.CenterVertically,
                    leadingContent = { Icon(painterResource(R.drawable.ic_label), contentDescription = null, tint = label.tint) },
                    trailingContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SmallIcon(R.drawable.ic_delete_outline, stringResource(R.string.delete_label)) { onDelete(label) }
                            if (order.size > 1) Box(
                                Modifier.size(48.dp).pointerInput(labels, order, i) {
                                    detectVerticalDragGestures(
                                        onDragStart = {
                                            distance = 0f
                                            dragged = i
                                        },
                                        onDragEnd = { dragged?.let { move(it, (it + (distance / step).roundToInt()).coerceIn(order.indices)) } },
                                        onDragCancel = { dragged = null },
                                    ) { change, y ->
                                        change.consume()
                                        distance = (distance + y).coerceIn(-i.toFloat() * step, (order.lastIndex - i).toFloat() * step)
                                    }
                                },
                                contentAlignment = Alignment.Center,
                            ) { Icon(painterResource(R.drawable.ic_drag), contentDescription = stringResource(R.string.drag_label), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    },
                    modifier = Modifier.clip(shapes.shape).semantics {
                        // Dragging needs eyes.
                        customActions = listOfNotNull(
                            if (i > 0) CustomAccessibilityAction(up) { move(i, i - 1); true } else null,
                            if (i < order.lastIndex) CustomAccessibilityAction(down) { move(i, i + 1); true } else null,
                        )
                    }.clickable(onClickLabel = stringResource(R.string.edit_label)) { onEdit(label) },
                ) { Text(label.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
    }
}

/** Asks for the name and colour of [label], or of a new one if that is null. */
@Composable
private fun LabelDialog(label: Label?, labels: List<Label>, onClose: () -> Unit, onSave: (String, Int) -> Unit) {
    var typed by remember { mutableStateOf(label?.name.orEmpty()) }
    var color by remember { mutableIntStateOf(label?.color ?: 0) }
    val name = typed.trim()
    val problem = nameProblem(name, label, labels)
    val ready = name.isNotEmpty() && problem == null
    val save = {
        onClose()
        if (name != label?.name || color != label.color) onSave(name, color)
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(if (label == null) R.string.new_label else R.string.edit_label)) },
        text = {
            Column {
                OutlinedTextField(
                    typed, onValueChange = { typed = it }, label = { Text(stringResource(R.string.label_name)) }, singleLine = true,
                    isError = problem != null, supportingText = { Text(problem?.let { stringResource(it) }.orEmpty()) },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (ready) save() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(Modifier.fillMaxWidth().padding(top = 8.dp).selectableGroup()) {
                    COLORS.forEachIndexed { i, (tint, title) ->
                        val about = stringResource(title)
                        Box(
                            Modifier.weight(1f).height(48.dp).clip(CircleShape).selectable(i == color, role = Role.RadioButton) { color = i }.semantics { contentDescription = about },
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(Modifier.size(32.dp).background(tint, CircleShape), contentAlignment = Alignment.Center) {
                                if (i == color) Icon(painterResource(R.drawable.ic_check), contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = save, enabled = ready) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.cancel)) } },
    )
}
