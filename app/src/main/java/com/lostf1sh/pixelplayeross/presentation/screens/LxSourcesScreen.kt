package com.lostf1sh.pixelplayeross.presentation.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.lostf1sh.pixelplayeross.R
import com.lostf1sh.pixelplayeross.data.lx.LxRepository
import com.lostf1sh.pixelplayeross.data.lx.LxSettings
import com.lostf1sh.pixelplayeross.presentation.components.CollapsibleCommonTopBar
import com.lostf1sh.pixelplayeross.presentation.components.MiniPlayerHeight
import com.lostf1sh.pixelplayeross.presentation.components.ToggleSegmentButton
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException
import javax.inject.Inject

@HiltViewModel
internal class LxViewModel @Inject constructor(private val repository: LxRepository) : ViewModel() {
    val settings = repository.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), LxSettings())
    val update = repository.update
    var busy by mutableStateOf(false)
        private set
    var message by mutableIntStateOf(0)
        private set

    private fun perform(failure: Int = R.string.lx_init_failed, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = 0
        viewModelScope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { message = failure }
            finally { busy = false }
        }
    }

    fun add(file: Uri? = null, url: String = "") = perform(R.string.lx_failed) {
        repository.importSource(file, url)
        message = R.string.lx_imported
    }

    fun toggle(id: String) = perform {
        if (id == settings.value.selected) repository.remove(id, delete = false) else repository.select(id)
    }

    fun delete(id: String) = perform { repository.remove(id, delete = true) }
    // DataStore serializes edits. Keep the controls in place and responsive while saving.
    fun prefer(type: String) {
        viewModelScope.launch {
            try { repository.prefer(type) }
            catch (_: IOException) { message = R.string.error_unknown }
        }
    }
    fun setAutoSwitch(enabled: Boolean) = perform(R.string.error_unknown) { repository.setAutoSwitch(enabled) }
    suspend fun search(code: String, query: String, page: Int) = repository.search(code, query, page)
}

@Composable
internal fun platformName(code: String) = stringResource(when (code) {
    "wy" -> R.string.lx_wy
    "kw" -> R.string.lx_kw
    "kg" -> R.string.lx_kg
    "tx" -> R.string.lx_tx
    "mg" -> R.string.lx_mg
    else -> error("Unknown platform")
})

@Composable
internal fun LxSourcesScreen(onBackClick: () -> Unit, viewModel: LxViewModel = hiltViewModel()) {
    val state by viewModel.settings.collectAsStateWithLifecycle()
    val update by viewModel.update.collectAsStateWithLifecycle()
    val bar = rememberCollapsibleListTopBarState()
    var showUrl by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) viewModel.add(file = it)
    }
    Box(Modifier.fillMaxSize().nestedScroll(bar.nestedScrollConnection)) {
        LazyColumn(
            state = bar.lazyListState,
            contentPadding = PaddingValues(
                start = 16.dp, end = 16.dp, top = bar.headerHeight + 8.dp,
                bottom = MiniPlayerHeight + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                ExpressiveSettingsGroup {
                    ActionSettingsItem(
                        title = stringResource(R.string.lx_add), subtitle = stringResource(R.string.lx_trust),
                        icon = { Icon(Icons.Rounded.LibraryMusic, null) },
                        primaryActionLabel = stringResource(R.string.lx_file),
                        onPrimaryAction = { picker.launch(arrayOf("*/*")) },
                        secondaryActionLabel = stringResource(R.string.lx_url),
                        onSecondaryAction = { showUrl = true }, enabled = !viewModel.busy,
                    )
                }
            }
            if (viewModel.busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            val message = viewModel.message
            if (message != 0 || state.sources.isEmpty()) item {
                Text(stringResource(if (message != 0) message else R.string.lx_empty),
                    modifier = Modifier.padding(8.dp), style = MaterialTheme.typography.bodyMedium,
                    color = if (message == 0 || message == R.string.lx_imported) MaterialTheme.colorScheme.onSurfaceVariant
                            else MaterialTheme.colorScheme.error)
            }
            items(state.sources, key = { it.id }) { source ->
                val enabled = source.id == state.selected
                val details = listOf(source.version, source.author, source.description).filter { it.isNotBlank() }
                ExpressiveSettingsGroup() {
                    SettingsItem(
                        title = source.name,
                        subtitle = (details.joinToString(" · ").ifBlank { "LX Music" }) +
                            if (enabled) "\n" + stringResource(R.string.lx_ready) else "",
                        leadingIcon = { RadioButton(selected = enabled, onClick = null) },
                        trailingIcon = {
                            IconButton(onClick = { deleting = source.id }, enabled = !viewModel.busy) {
                                Icon(Icons.Rounded.DeleteOutline, stringResource(R.string.delete_action))
                            }
                        },
                        onClick = { viewModel.toggle(source.id) },
                    )
                }
            }
            if (state.selected != null) item(key = "lx_quality") {
                SwitchSettingItem(
                    title = stringResource(R.string.lx_auto_switch),
                    subtitle = stringResource(R.string.lx_auto_switch_summary),
                    checked = state.autoSwitch,
                    onCheckedChange = viewModel::setAutoSwitch,
                    enabled = !viewModel.busy,
                )
                Spacer(Modifier.height(12.dp))
                val names = state.platforms.keys.map { platformName(it) }
                Text(stringResource(R.string.lx_quality), style = MaterialTheme.typography.titleMedium)
                Text(names.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
                val options = state.platforms.values.flatten().distinct()
                val quality = state.quality.takeIf { it in options } ?: options.firstOrNull()
                FlowRow(
                    modifier = Modifier.padding(top = 8.dp).selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    options.forEach { type ->
                        val active = type == quality
                        ToggleSegmentButton(
                            modifier = Modifier.widthIn(min = 92.dp).width(IntrinsicSize.Max).height(48.dp)
                                .semantics { role = Role.RadioButton; selected = active },
                            text = type.uppercase(),
                            active = active,
                            activeColor = MaterialTheme.colorScheme.primary,
                            inactiveColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            activeContentColor = MaterialTheme.colorScheme.onPrimary,
                            inactiveContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            activeCornerRadius = 24.dp,
                            onClick = { if (!active) viewModel.prefer(type) },
                        )
                    }
                }
            }
        }
        CollapsibleCommonTopBar(title = stringResource(R.string.lx_sources), collapseFraction = bar.collapseFraction,
            headerHeight = bar.headerHeight, onBackClick = onBackClick)
    }

    if (showUrl) {
        var url by rememberSaveable { mutableStateOf("") }
        AlertDialog(onDismissRequest = { showUrl = false }, title = { Text(stringResource(R.string.lx_url)) },
            text = {
                OutlinedTextField(value = url, onValueChange = { url = it }, singleLine = true,
                    label = { Text(stringResource(R.string.lx_link)) }, placeholder = { Text("https://…") })
            },
            confirmButton = {
                TextButton(enabled = url.trim().toHttpUrlOrNull() != null, onClick = {
                    viewModel.add(url = url.trim())
                    showUrl = false
                }) { Text(stringResource(R.string.lx_add)) }
            },
            dismissButton = { TextButton(onClick = { showUrl = false }) { Text(stringResource(R.string.cancel)) } })
    }
    state.sources.find { it.id == deleting }?.let { source ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text(stringResource(R.string.lx_remove, source.name)) },
            confirmButton = {
                TextButton(onClick = { viewModel.delete(source.id); deleting = null }) { Text(stringResource(R.string.delete_action)) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) } })
    }
    update?.takeIf { it.sourceId == state.selected }?.let { notice ->
        val handler = LocalUriHandler.current
        val dismiss = { viewModel.update.value = null }
        AlertDialog(onDismissRequest = dismiss, title = { Text(stringResource(R.string.lx_update)) },
            text = { Text(notice.log) }, confirmButton = {
                TextButton(onClick = dismiss) { Text(stringResource(R.string.ok)) }
            }, dismissButton = {
                notice.url?.toHttpUrlOrNull()?.let { url ->
                    TextButton(onClick = { dismiss(); runCatching { handler.openUri(url.toString()) } }) {
                        Text(stringResource(R.string.lx_open))
                    }
                }
            })
    }
}
