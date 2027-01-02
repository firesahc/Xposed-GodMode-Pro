package com.firesahc.xposed.godmodepro.manager

import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import com.firesahc.xposed.godmodepro.R
import com.firesahc.xposed.godmodepro.backup.RuleArchive
import com.firesahc.xposed.godmodepro.backup.RuleImportPlanner.*
import com.firesahc.xposed.godmodepro.rule.Rule
import com.firesahc.xposed.godmodepro.rule.RuleCodec
import com.firesahc.xposed.godmodepro.storage.RuleManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.reflect.KMutableProperty0

/** A rotated Activity retains the request. A restarted process has lost its in-memory transfer. */
@Composable
internal fun <I> documentPicker(
    contract: ActivityResultContract<I, Uri?>, pending: KMutableProperty0<Boolean>,
    cancelled: () -> Unit = {}, receive: (Uri) -> Unit
): (I) -> Unit {
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(contract) { uri ->
        val belongs = pending.get()
        pending.set(false)
        if (uri == null) {
            if (belongs) cancelled()
        } else {
            if (belongs) receive(uri)
            else Toast.makeText(context, R.string.transfer_reselect, Toast.LENGTH_LONG).show()
        }
    }
    return launch@{ input ->
        if (pending.get()) return@launch
        pending.set(true)
        try {
            picker.launch(input)
        } catch (failure: RuntimeException) {
            pending.set(false)
            cancelled()
            if (failure !is ActivityNotFoundException && failure !is SecurityException) throw failure
            Toast.makeText(context, R.string.transfer_no_picker, Toast.LENGTH_LONG).show()
        }
    }
}

private fun Rule.key() = packageName() + "/" + id()

internal fun exportFileName(pkg: String?): String {
    val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
    val prefix = pkg?.let { it.take(96) + "_" }.orEmpty()
    return "GodModePro_$prefix$stamp.zip"
}

@Composable
internal fun TransferResult.render(): String = when (this) {
    is TransferResult.Exported -> stringResource(R.string.transfer_export_result, apps, rules, disabled, pictures)
    is TransferResult.Imported -> {
        val deliveryText = stringResource(when (delivery) {
            RuleManager.Delivery.NONE -> R.string.transfer_delivery_none
            RuleManager.Delivery.SENT -> R.string.transfer_delivery_sent
            RuleManager.Delivery.PARTIAL -> R.string.transfer_delivery_partial
            RuleManager.Delivery.PENDING -> R.string.transfer_delivery_pending
        })
        stringResource(R.string.transfer_import_result, apps, added + replaced, added, replaced, skipped,
            pictures, deliveryText)
    }
    is TransferResult.Failure -> when (this) {
        TransferResult.Failure.UNSUPPORTED -> stringResource(R.string.transfer_unsupported, RuleCodec.SCHEMA)
        TransferResult.Failure.IMPORT_PREVIEW -> stringResource(R.string.transfer_import_preview_error)
        TransferResult.Failure.PERMISSION -> stringResource(R.string.transfer_permission_error)
        TransferResult.Failure.READ -> stringResource(R.string.transfer_read_error)
        TransferResult.Failure.EXPORT_STALE -> stringResource(R.string.rule_selection_changed)
        TransferResult.Failure.EXPORT_PREVIEW -> stringResource(R.string.transfer_export_preview_error)
        TransferResult.Failure.OUTPUT -> stringResource(R.string.transfer_output_error)
        TransferResult.Failure.EXPORT -> stringResource(R.string.transfer_export_error)
        TransferResult.Failure.IMPORT_STALE -> stringResource(R.string.transfer_import_stale)
        TransferResult.Failure.LOCAL_READ -> stringResource(R.string.transfer_local_read_error)
        TransferResult.Failure.WRITE -> stringResource(R.string.transfer_write_error)
    }
}

@Composable
internal fun RuleTransferScreen(model: ManagerModel, importing: Boolean, back: () -> Unit, save: (String) -> Unit) {
    val transfer = model.transfer
    val context = LocalContext.current
    if (transfer.busy) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        Preference(stringResource(when {
            !importing -> R.string.transfer_exporting
            transfer.committing -> R.string.transfer_writing
            else -> R.string.transfer_reading
        }))
        return
    }
    val finished = transfer.archive == null && transfer.exportEntries.isEmpty()
    transfer.result?.let { result ->
        val dismiss = { transfer.clearResult(); if (finished) back() }
        AlertDialog(onDismissRequest = dismiss, text = {
            Text(result.render(), Modifier.verticalScroll(rememberScrollState()))
        }, confirmButton = {
            TextButton(onClick = dismiss) { Text(stringResource(android.R.string.ok)) }
        })
    }
    if (finished) {
        // Never reconstruct a lost selection from the current album after process death.
        if (transfer.result == null) Preference(stringResource(R.string.transfer_lost), onClick = back)
        return
    }
    val archive = transfer.archive
    val entries = transfer.exportEntries
    val exportIndex = remember(entries) { entries.associateBy { it.transferKey() } }
    val apps = remember(archive, entries) {
        archive?.apps() ?: entries.groupBy { it.rule().packageName() }.map { (pkg, rows) ->
            RuleArchive.App(pkg, rows.map { RuleArchive.Row(it.rule(), it.enabled(), null) })
        }
    }
    val keys = remember(apps) { apps.associate { a -> a.packageName() to a.rows().map { it.rule().key() } } }
    val selected = transfer.selected
    fun select(ids: Collection<String>, check: Boolean) {
        transfer.selected = if (check) transfer.selected + ids else transfer.selected - ids.toSet()
    }
    val knownApps = remember(model.apps) { model.apps.orEmpty().associateBy { it.pkg } }
    val labels by produceState<Map<String, String?>>(emptyMap(), keys, knownApps) {
        value = withContext(Dispatchers.IO) {
            val pm = context.packageManager
            keys.keys.associateWith { pkg ->
                ensureActive()
                knownApps[pkg]?.takeIf { it.icon != null }?.let { return@associateWith it.label }
                try {
                    pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString()
                } catch (_: PackageManager.NameNotFoundException) { null }
                catch (_: RuntimeException) { ensureActive(); null }
            }
        }
    }
    val plan = if (importing) transfer.plan else null
    val decisions = remember(plan) { plan?.items()?.associateBy { it.key() }.orEmpty() }
    val overlaps = remember(plan) {
        plan?.let(::overlappingImportKeys).orEmpty()
    }
    val local = remember(transfer.local) { transfer.local.associateBy { it.rule().key() } }
    val all = remember(keys) { keys.values.flatten() }
    val disabled = remember(apps, selected) {
        apps.sumOf { app -> app.rows().count { !it.enabled() && it.rule().key() in selected } }
    }
    var expanded by rememberSaveable { mutableStateOf(apps.singleOrNull()?.packageName()) }
    val windows = remember(apps, expanded) {
        apps.firstOrNull { it.packageName() == expanded }?.rows()?.groupBy { it.rule().window() }.orEmpty()
    }
    val hints = remember(windows) { windowHints(windows.keys.toList()) }
    val overwriting = plan?.items()?.any { it.applied() && it.kind() != Kind.ADD } == true
    var confirming by remember(plan) { mutableStateOf(false) }
    val enabled = selected.isNotEmpty() && !model.saving && !transfer.choosingExport && (!importing ||
        (plan != null && plan.replace() == transfer.replace && plan.errors().isEmpty() && plan.changes() > 0))
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f)) {
            item {
                Section(stringResource(R.string.transfer_scope,
                    keys.values.count { ids -> ids.any { it in selected } }, selected.size, all.size))
                if (archive != null) {
                    val missing = labels.values.count { it == null }
                    Preference(stringResource(R.string.transfer_archive, apps.size,
                        apps.sumOf { app -> app.rows().count { it.picture() != null } }),
                        if (missing > 0) stringResource(R.string.transfer_missing, missing) else null)
                    ArchiveModes(transfer)
                    if (plan != null) PlanSummary(plan)
                } else {
                    if (disabled > 0) Preference(stringResource(R.string.transfer_disabled, disabled))
                }
            }
            items(archive?.warnings().orEmpty().distinct()) { Warning(it) }
            items(plan?.errors().orEmpty()) { Warning(it) }
            item {
                Divider()
                val title = stringResource(R.string.transfer_all)
                val state = selectionState(all, selected)
                Row(Modifier.fillMaxWidth().clickable { select(all, state != ToggleableState.On) }
                    .padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    TriStateCheckbox(state, onClick = { select(all, state != ToggleableState.On) },
                        modifier = Modifier.semantics { contentDescription = title })
                    Text(title)
                }
            }
            apps.forEach { app ->
                val pkg = app.packageName()
                val ids = keys.getValue(pkg)
                item(key = pkg) {
                    val label = labels[pkg] ?: knownApps[pkg]?.takeIf { it.icon != null }?.label
                    val scope = stringResource(R.string.transfer_app_count, ids.count { it in selected }, ids.size)
                    val added = ids.count { decisions[it]?.kind() == Kind.ADD }
                    val conflicts = ids.count { decisions[it]?.kind() == Kind.CONFLICT }
                    val states = ids.count { decisions[it]?.kind() == Kind.STATE }
                    val info = listOfNotNull(
                        if (pkg in labels && label == null) stringResource(R.string.transfer_unavailable) else null,
                        if (added > 0) stringResource(R.string.transfer_app_added, added) else null,
                        if (conflicts > 0) stringResource(R.string.transfer_app_conflicts, conflicts) else null,
                        if (states > 0) stringResource(R.string.transfer_app_states, states) else null,
                        if (app.rows().any { it.rule().key() in overlaps })
                            stringResource(R.string.transfer_overlap) else null)
                    AppSelectionHeader(pkg, label, knownApps[pkg]?.icon, scope, info.joinToString(" · "),
                        selectionState(ids, selected), expanded == pkg, { select(ids, it) }) {
                        expanded = if (expanded == pkg) null else pkg
                    }
                }
                if (expanded == pkg) {
                    // Keep rows lazy while drawing one continuous panel for the whole application.
                    windows.entries.forEachIndexed { group, (window, rows) ->
                        itemsIndexed(rows, key = { _, row -> row.rule().key() }) { index, row ->
                            val key = row.rule().key()
                            val last = group == windows.size - 1 && index == rows.lastIndex
                            val bottom = if (last) 16.dp else 0.dp
                            val heading = stringResource(R.string.rule_window_heading, windowKind(window), window.shortHost())
                            val single = rows.size == 1
                            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)
                                .clip(RoundedCornerShape(0.dp, 0.dp, bottom, bottom)).background(rulePanelColor())
                                .padding(start = 12.dp, end = 4.dp, bottom = if (last) 6.dp else 0.dp)) {
                                if (group != 0 || index != 0) Divider(
                                    Modifier.padding(start = if (index == 0 && !single) 4.dp else 52.dp, end = 12.dp),
                                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.09f))
                                if (!single && index == 0) {
                                    Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp)
                                        .semantics { heading() }) {
                                        Text(heading, style = MaterialTheme.typography.subtitle2)
                                        hints[window]?.let { Summary(it.render()) }
                                    }
                                }
                                // Imports never borrow a local image.
                                val image = if (importing) row.picture()?.let { rememberArchiveThumbnail(it) }
                                    else exportIndex[key]?.let { rememberRuleThumbnail(it) }
                                val caption = if (single) transferWindowCaption(row.rule(), heading, hints[window]) else null
                                TransferRow(row, image, caption, key in selected, decisions[key],
                                    key in overlaps, decisions[key]?.original()?.let { local[it.key()]?.enabled() }) { select(listOf(key), it) }
                            }
                        }
                    }
                }
                item { Spacer(Modifier.height(16.dp)) }
            }
        }
        Divider()
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = back) { Text(stringResource(R.string.cancel)) }
            Spacer(Modifier.width(12.dp))
            Button(enabled = enabled, onClick = {
                if (!importing) {
                    save(exportFileName(selected.map { it.substringBefore('/') }.distinct().singleOrNull()))
                } else if (overwriting) confirming = true else transfer.commit()
            }) {
                Text(stringResource(when {
                    !importing -> R.string.transfer_export
                    overwriting -> R.string.transfer_review_replace
                    else -> R.string.transfer_confirm
                }))
            }
        }
    }
    if (confirming && enabled && plan != null && transfer.replace) {
        AlertDialog(onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.transfer_overwrite_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    PlanSummary(plan)
                    Preference(stringResource(R.string.transfer_overwrite_warning))
                }
            },
            confirmButton = {
                TextButton(onClick = { confirming = false; transfer.commit() }) {
                    Text(stringResource(R.string.transfer_overwrite_confirm), color = MaterialTheme.colors.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.cancel)) }
            })
    }
}

private fun selectionState(ids: List<String>, selected: Set<String>) =
    when (ids.count { it in selected }) {
        0 -> ToggleableState.Off
        ids.size -> ToggleableState.On
        else -> ToggleableState.Indeterminate
    }

@Composable
private fun AppSelectionHeader(
    pkg: String, label: String?, knownIcon: ImageBitmap?, scope: String, info: String,
    state: ToggleableState, expanded: Boolean, select: (Boolean) -> Unit, expand: () -> Unit
) {
    val pm = LocalContext.current.packageManager
    val icon by produceState(knownIcon, pkg, knownIcon) {
        value = knownIcon ?: withContext(Dispatchers.IO) {
            try {
                pm.getApplicationIcon(pkg).toBitmap(112, 112).asImageBitmap()
            } catch (_: PackageManager.NameNotFoundException) { null }
            catch (_: RuntimeException) { ensureActive(); null }
        }
    }
    val bottom = if (expanded) 0.dp else 16.dp
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp)
        .clip(RoundedCornerShape(16.dp, 16.dp, bottom, bottom)).background(rulePanelColor())
        .then(if (expanded) Modifier.background(MaterialTheme.colors.primary.copy(alpha = 0.10f)) else Modifier)
        .clickable(onClick = expand).heightIn(min = 80.dp)
        .padding(start = 6.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        TriStateCheckbox(state, onClick = { select(state != ToggleableState.On) },
            modifier = Modifier.semantics { contentDescription = label ?: pkg })
        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
            val bitmap = icon
            if (bitmap != null) Image(bitmap, null, Modifier.fillMaxSize())
            else Box(Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colors.surface),
                contentAlignment = Alignment.Center) {
                Text(pkg.substringAfterLast('.').take(1).uppercase(), fontWeight = FontWeight.SemiBold)
            }
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(label ?: pkg, style = MaterialTheme.typography.subtitle1, fontWeight = FontWeight.SemiBold,
                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
            if (label != null) Text(pkg, style = MaterialTheme.typography.caption,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.68f))
            Summary(scope)
            if (info.isNotEmpty()) Summary(info)
        }
        Icon(if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
            stringResource(if (expanded) R.string.transfer_fold else R.string.transfer_expand))
    }
}

@Composable
private fun ArchiveModes(transfer: RuleTransfer) {
    Section(stringResource(R.string.transfer_mode))
    Mode(!transfer.replace, R.string.transfer_merge, R.string.transfer_merge_hint) { transfer.replace = false }
    Mode(transfer.replace, R.string.transfer_replace, R.string.transfer_replace_hint) { transfer.replace = true }
}

@Composable
private fun Mode(selected: Boolean, title: Int, hint: Int, choose: () -> Unit) {
    Row(Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = choose)
        .padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick = null)
        Column(Modifier.padding(start = 12.dp)) {
            Text(stringResource(title))
            Summary(stringResource(hint))
        }
    }
}

@Composable
private fun Warning(code: String) {
    val message = when (code.substringBefore(':')) {
        "SELECTION" -> R.string.transfer_none
        "INVALID_APP" -> R.string.transfer_bad_app
        "LEGACY_PREVIEW" -> R.string.transfer_legacy_picture
        "DUPLICATE_BEHAVIOR" -> R.string.transfer_duplicate
        "SNAPSHOT_TOO_LONG" -> R.string.transfer_capacity
        else -> R.string.transfer_invalid
    }
    val pkg = code.substringAfter(':', "")
    Text((if (pkg.isNotBlank()) "$pkg · " else "") + stringResource(message),
        Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        style = MaterialTheme.typography.body2, color = MaterialTheme.colors.error)
}

@Composable
private fun PlanSummary(plan: Plan) {
    val added = plan.items().count { it.kind() == Kind.ADD }
    val unchanged = plan.items().count { it.kind() == Kind.SAME || it.kind() == Kind.DUPLICATE }
    val kept = plan.items().size - plan.changes() - unchanged
    if (plan.errors().isEmpty()) {
        Preference(if (plan.changes() == 0) stringResource(R.string.transfer_unchanged)
            else stringResource(R.string.transfer_changes, plan.changes(), plan.pictures()),
            stringResource(R.string.transfer_stats, added, plan.changes() - added, kept, unchanged))
    }
}

private fun Item.summary(): Int = when (kind()) {
    Kind.ADD -> R.string.transfer_new
    Kind.SAME -> R.string.transfer_existing
    Kind.DUPLICATE -> R.string.transfer_same_behavior
    Kind.STATE -> if (applied()) R.string.transfer_change_state else R.string.transfer_keep_state
    Kind.CONFLICT -> if (applied()) R.string.transfer_change_definition else R.string.transfer_keep_definition
}

@Composable
private fun TransferRow(
    row: RuleArchive.Row, image: ImageBitmap?, windowCaption: String?, selected: Boolean, item: Item?,
    overlap: Boolean, localEnabled: Boolean?, select: (Boolean) -> Unit
) {
    val rule = row.rule()
    val key = rule.key()
    val conflict = selected && (item?.kind() == Kind.CONFLICT || item?.kind() == Kind.STATE)
    var details by remember(key) { mutableStateOf(false) }
    val title = ruleTitle(rule)
    Column {
        Row(Modifier.fillMaxWidth().clickable { details = !details }.heightIn(min = 72.dp).padding(start = 4.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Checkbox(selected, onCheckedChange = select, modifier = Modifier.semantics { contentDescription = title })
            RuleThumbnail(rule, image)
            Column(Modifier.weight(1f).padding(vertical = 10.dp, horizontal = 10.dp)) {
                Text(title)
                Summary(ruleActionSummary(rule) + if (row.enabled()) "" else " · " + stringResource(R.string.rule_disabled))
                if (windowCaption != null) Text(windowCaption, style = MaterialTheme.typography.caption,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.65f))
                if (item != null && selected) {
                    Text(stringResource(item.summary()), style = MaterialTheme.typography.body2,
                        color = if (conflict) MaterialTheme.colors.error else MaterialTheme.colors.primary)
                    if (overlap && item.applied()) Summary(stringResource(R.string.transfer_overlap_hint))
                }
            }
            Icon(if (details) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                stringResource(R.string.rule_details))
        }
        if (details) {
            if (conflict && item?.original() != null) {
                Section(stringResource(R.string.transfer_local) + " · " +
                    stringResource(if (localEnabled == true) R.string.transfer_enabled else R.string.rule_disabled))
                RuleDefinition(item.original())
                Section(stringResource(R.string.transfer_incoming) + " · " +
                    stringResource(if (row.enabled()) R.string.transfer_enabled else R.string.rule_disabled))
            }
            RuleDefinition(rule)
        }
    }
}

private val archiveDecoders = Semaphore(2)

@Composable
private fun rememberArchiveThumbnail(picture: RuleArchive.Picture): ImageBitmap? {
    // Archive images never consult or populate the local album cache, even for identical UUIDs.
    return key(picture) {
        val image by produceState<ImageBitmap?>(null) {
            value = withContext(Dispatchers.IO) {
                archiveDecoders.withPermit {
                    try {
                        if (picture.file().length() !in 1L..RuleManager.MAX_PREVIEW_BYTES.toLong()) return@withPermit null
                        val preview = RuleManager.Preview(picture.file().readBytes(), picture.region())
                        decodePreview(preview, true)?.asImageBitmap()
                    } catch (_: IOException) { null }
                    catch (_: RuntimeException) { ensureActive(); null }
                    catch (_: OutOfMemoryError) { null }
                }
            }
        }
        image
    }
}
