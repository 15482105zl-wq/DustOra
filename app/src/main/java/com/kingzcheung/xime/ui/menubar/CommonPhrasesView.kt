package com.kingzcheung.xime.ui.menubar

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kingzcheung.xime.clipboard.CommonPhrase
import com.kingzcheung.xime.clipboard.CommonPhraseOps
import com.kingzcheung.xime.clipboard.CommonPhraseStore

/** Which side of the panel is showing: clipboard history, or the saved phrases. */
internal enum class ClipboardPhrasesPage { Clipboard, Phrases }

/**
 * The panel's top row, as the boss asked for it: back on the left, 「剪贴板 | 常用语」in the middle,
 * and on the phrases side the sort and add buttons on the right.
 */
@Composable
internal fun ClipboardPhrasesHeader(
    page: ClipboardPhrasesPage,
    sorting: Boolean,
    onBack: () -> Unit,
    onPage: (ClipboardPhrasesPage) -> Unit,
    onToggleSort: () -> Unit,
    onAddPhrase: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp).testTag("clipboard-phrases-header"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HeaderCircleButton(Icons.AutoMirrored.Filled.ArrowBack, "返回", "clipboard-phrases-back", onBack)
        Spacer(Modifier.weight(1f))
        Row(
            Modifier.clip(RoundedCornerShape(50))
                .background(colors.onSurface.copy(alpha = .08f)).padding(3.dp),
        ) {
            HeaderTab("剪贴板", page == ClipboardPhrasesPage.Clipboard, "clipboard-page-clipboard") {
                onPage(ClipboardPhrasesPage.Clipboard)
            }
            HeaderTab("常用语", page == ClipboardPhrasesPage.Phrases, "clipboard-page-phrases") {
                onPage(ClipboardPhrasesPage.Phrases)
            }
        }
        Spacer(Modifier.weight(1f))
        if (page == ClipboardPhrasesPage.Phrases) {
            HeaderCircleButton(
                if (sorting) Icons.Default.Check else Icons.AutoMirrored.Filled.List,
                if (sorting) "完成排序" else "排序常用语", "phrases-sort", onToggleSort,
            )
            Spacer(Modifier.width(6.dp))
            HeaderCircleButton(Icons.Default.Add, "新增常用语", "phrases-add", onAddPhrase)
        } else {
            // Keep the tabs centred: the same width the two phrase buttons take
            // (40dp circles in 48dp touch targets, 6dp apart).
            Spacer(Modifier.width(102.dp))
        }
    }
}

@Composable
private fun HeaderTab(label: String, selected: Boolean, tag: String, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.clip(RoundedCornerShape(50))
            .background(if (selected) colors.surface else Color.Transparent)
            .semantics { this.selected = selected }
            .clickable(role = Role.Tab, onClick = onClick)
            .testTag(tag)
            .padding(horizontal = 18.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (selected) colors.onSurface else colors.onSurfaceVariant,
            fontSize = 14.sp, lineHeight = 20.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

@Composable
private fun HeaderCircleButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    tag: String,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.minimumInteractiveComponentSize().size(40.dp).clip(CircleShape)
            .background(colors.onSurface.copy(alpha = .08f))
            .clickable(role = Role.Button, onClick = onClick)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, Modifier.size(19.dp), tint = colors.onSurface)
    }
}

/** The editor the header's + opens: a phrase being added (null id) or edited. */
internal data class PhraseDraft(val id: String?, val text: String, val category: String)

/**
 * The phrases side: one card per phrase, tap to put it into the text. Categories (the old clipboard
 * groups, migrated) show as chips when there are any. Sorting is long-press drag, like the groups.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CommonPhrasesView(
    sorting: Boolean,
    draft: PhraseDraft?,
    onDraft: (PhraseDraft?) -> Unit,
    onSelectText: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val store = remember(context) { CommonPhraseStore.getInstance(context) }
    val phrases by store.phrases.collectAsState()
    val colors = MaterialTheme.colorScheme
    val categories = remember(phrases) { CommonPhraseOps.categories(phrases) }
    var category by remember { mutableStateOf<String?>(null) }
    val shownCategory = category?.takeIf { it in categories }
    val shown = remember(phrases, shownCategory) {
        if (shownCategory == null) phrases else phrases.filter { it.category == shownCategory }
    }
    var menuFor by remember { mutableStateOf<String?>(null) }
    var confirmingDelete by remember { mutableStateOf<CommonPhrase?>(null) }

    Column(modifier.fillMaxSize().testTag("common-phrases")) {
        if (categories.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                CategoryChip("全部", shownCategory == null, "phrases-category:all") { category = null }
                categories.forEach { name ->
                    CategoryChip(name, shownCategory == name, "phrases-category:$name") { category = name }
                }
            }
        }
        if (sorting && shown.size > 1) {
            Text(
                "长按拖动排序",
                color = colors.onSurfaceVariant.copy(alpha = .8f), fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
            )
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (shown.isEmpty()) {
                Column(
                    Modifier.fillMaxSize().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        if (phrases.isEmpty()) "还没有常用语。点右上角 + 新增，存下经常要发的话。"
                        else "「$shownCategory」里还没有常用语。",
                        color = colors.onSurfaceVariant, fontSize = 14.sp,
                    )
                    Spacer(Modifier.size(12.dp))
                    TextButton(
                        onClick = { onDraft(PhraseDraft(null, "", shownCategory.orEmpty())) },
                        modifier = Modifier.testTag("phrases-empty-add"),
                    ) { Text("新增常用语") }
                }
            } else {
                val drag = rememberDragOrder(shown.map { it.id }) { ids -> store.reorder(ids) }
                val byId = remember(shown) { shown.associateBy { it.id } }
                val rows = if (sorting) drag.order.mapNotNull(byId::get) else shown
                LazyColumn(
                    Modifier.fillMaxSize().testTag("phrases-list"),
                    state = drag.list,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(rows, key = { it.id }) { phrase ->
                        val dragging = sorting && drag.dragging == phrase.id
                        Row(
                            Modifier.fillMaxWidth()
                                .then(if (sorting) dragOrderItem(drag, phrase.id) else Modifier)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (dragging) androidx.compose.ui.graphics.lerp(
                                        phraseCardColor(), colors.primary, .2f)
                                    else phraseCardColor())
                                .border(
                                    if (dragging) 2.dp else .5.dp,
                                    if (dragging) colors.primary
                                    else colors.onSurface.copy(alpha = .08f),
                                    RoundedCornerShape(12.dp))
                                .combinedClickable(
                                    role = Role.Button,
                                    onClick = { if (!sorting) onSelectText(phrase.text) },
                                    onLongClick = { if (!sorting) menuFor = phrase.id },
                                    onLongClickLabel = "更多操作",
                                )
                                .heightIn(min = 48.dp)
                                .padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp)
                                .testTag("phrase:${phrase.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                phrase.text,
                                Modifier.weight(1f),
                                color = colors.onSurface, fontSize = 16.sp, lineHeight = 23.sp,
                                maxLines = 3, overflow = TextOverflow.Ellipsis,
                            )
                            if (sorting) {
                                Icon(
                                    Icons.Default.DragIndicator, "长按拖动",
                                    Modifier.size(20.dp).padding(end = 8.dp),
                                    tint = colors.onSurfaceVariant.copy(alpha = .6f),
                                )
                            } else {
                                Box {
                                    Box(
                                        Modifier.size(36.dp).clip(CircleShape)
                                            .clickable(role = Role.Button) { menuFor = phrase.id }
                                            .testTag("phrase-more:${phrase.id}"),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            Icons.Default.MoreVert, "更多操作",
                                            Modifier.size(18.dp), tint = colors.onSurfaceVariant,
                                        )
                                    }
                                    DropdownMenu(
                                        expanded = menuFor == phrase.id,
                                        onDismissRequest = { menuFor = null },
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("编辑") },
                                            leadingIcon = { Icon(Icons.Default.Edit, null) },
                                            onClick = {
                                                menuFor = null
                                                onDraft(PhraseDraft(phrase.id, phrase.text, phrase.category))
                                            },
                                            modifier = Modifier.testTag("phrase-edit:${phrase.id}"),
                                        )
                                        DropdownMenuItem(
                                            text = { Text("删除", color = colors.error) },
                                            leadingIcon = {
                                                Icon(Icons.Default.DeleteOutline, null, tint = colors.error)
                                            },
                                            onClick = { menuFor = null; confirmingDelete = phrase },
                                            modifier = Modifier.testTag("phrase-delete:${phrase.id}"),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            draft?.let { editing ->
                PhraseEditor(
                    draft = editing,
                    onDismiss = { onDraft(null) },
                    onSave = { text, phraseCategory ->
                        val ok = if (editing.id == null) store.add(text, phraseCategory)
                        else store.edit(editing.id, text, phraseCategory)
                        if (ok) onDraft(null)
                        ok
                    },
                )
            }
            confirmingDelete?.let { phrase ->
                val cardColors = com.kingzcheung.xime.ui.keyboard.keyboardCardColors()
                Box(
                    Modifier.fillMaxSize().background(cardColors.scrim)
                        .clickable { confirmingDelete = null }
                        .testTag("phrase-delete-confirm"),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        Modifier.padding(horizontal = 24.dp).clip(RoundedCornerShape(16.dp))
                            .background(cardColors.card)
                            .clickable(interactionSource = androidx.compose.foundation.interaction.MutableInteractionSource(),
                                indication = null) {}
                            .padding(16.dp),
                    ) {
                        Text("删除这条常用语？", fontSize = 16.sp, fontWeight = FontWeight.Medium,
                            color = cardColors.text)
                        Spacer(Modifier.size(8.dp))
                        Text(phrase.text, fontSize = 14.sp, color = cardColors.text.copy(alpha = .75f),
                            maxLines = 3, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.size(12.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(
                                onClick = { confirmingDelete = null },
                                colors = ButtonDefaults.textButtonColors(contentColor = cardColors.text),
                            ) { Text("取消") }
                            TextButton(onClick = {
                                store.delete(phrase.id)
                                confirmingDelete = null
                            }) { Text("删除", color = colors.error) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryChip(label: String, selected: Boolean, tag: String, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.clip(RoundedCornerShape(6.dp))
            .background(if (selected) colors.secondaryContainer else Color.Transparent)
            .semantics { this.selected = selected }
            .clickable(role = Role.Tab, onClick = onClick)
            .testTag(tag)
            .padding(horizontal = 8.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant,
            fontSize = 13.sp, lineHeight = 18.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

/** Add / edit form over the phrases list; the category is optional (empty = the plain list). */
@Composable
internal fun PhraseEditor(draft: PhraseDraft, onDismiss: () -> Unit, onSave: (String, String) -> Boolean) {
    val colors = MaterialTheme.colorScheme
    val cardColors = com.kingzcheung.xime.ui.keyboard.keyboardCardColors()
    var text by remember(draft) { mutableStateOf(draft.text) }
    var category by remember(draft) { mutableStateOf(draft.category) }
    var failed by remember(draft) { mutableStateOf(false) }
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = cardColors.text, unfocusedTextColor = cardColors.text,
        cursorColor = cardColors.text,
        focusedBorderColor = colors.primary, unfocusedBorderColor = cardColors.text.copy(alpha = 0.3f),
        focusedLabelColor = colors.primary, unfocusedLabelColor = cardColors.text.copy(alpha = 0.6f),
    )
    BoxWithConstraints(
        Modifier.fillMaxSize().background(cardColors.scrim)
            .clickable { if (text == draft.text && category == draft.category) onDismiss() }
            .testTag("phrase-editor"),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.padding(horizontal = 16.dp).heightIn(max = maxHeight - 24.dp)
                .clip(RoundedCornerShape(16.dp)).background(cardColors.card)
                .clickable(interactionSource = androidx.compose.foundation.interaction.MutableInteractionSource(),
                    indication = null) {}.padding(16.dp),
        ) {
            Text(if (draft.id == null) "新增常用语" else "编辑常用语",
                fontSize = 16.sp, fontWeight = FontWeight.Medium, color = cardColors.text)
            Spacer(Modifier.size(12.dp))
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text("常用语") },
                    modifier = Modifier.fillMaxWidth().testTag("phrase-editor-text"),
                    minLines = 2, maxLines = 3, colors = fieldColors)
                Spacer(Modifier.size(8.dp))
                OutlinedTextField(value = category, onValueChange = { category = it }, label = { Text("分类（可不填）") },
                    modifier = Modifier.fillMaxWidth().testTag("phrase-editor-category"),
                    singleLine = true, colors = fieldColors)
                if (failed) Text("保存失败，请再试一次", color = colors.error, fontSize = 13.sp,
                    modifier = Modifier.padding(top = 6.dp))
            }
            Spacer(Modifier.size(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onDismiss,
                    colors = ButtonDefaults.textButtonColors(contentColor = cardColors.text)) { Text("取消") }
                Spacer(Modifier.width(8.dp))
                Button(onClick = { failed = !onSave(text, category) }, enabled = text.isNotBlank(),
                    modifier = Modifier.testTag("phrase-editor-save")) { Text("保存") }
            }
        }
    }
}

/** Cards sit just above the panel in the theme's own colors, like the clipboard cards. */
@Composable
private fun phraseCardColor(): Color {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < .5f
    return androidx.compose.ui.graphics.lerp(colors.surface, colors.onSurface, if (dark) .10f else .06f)
        .copy(alpha = 1f)
}
