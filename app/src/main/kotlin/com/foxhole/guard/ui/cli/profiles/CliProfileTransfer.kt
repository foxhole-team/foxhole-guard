package com.foxhole.guard.ui.cli.profiles

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.foxhole.core.model.ProfileSourceType
import com.foxhole.guard.R
import com.foxhole.guard.core.data.readLocalProfileImportUtf8Capped
import com.foxhole.guard.ui.HomeViewModel
import com.foxhole.guard.ui.ProfilesExportSelectionState
import com.foxhole.guard.ui.cli.CliSpacing
import com.foxhole.guard.ui.cli.CliTopNoticeHost
import com.foxhole.guard.ui.cli.CliType
import com.foxhole.guard.ui.cli.LocalCliColors
import com.foxhole.guard.ui.cli.LocalCliPanelAppearance
import com.foxhole.guard.ui.cli.components.CliButton
import com.foxhole.guard.ui.cli.components.CliElbowLine
import com.foxhole.guard.ui.cli.components.CliModalCloseButton
import com.foxhole.guard.ui.cli.components.CliPanel
import com.foxhole.guard.ui.cli.components.CliSpinner
import com.foxhole.guard.ui.cli.components.cliModalSurfaceColor
import com.foxhole.guard.ui.emitError
import com.foxhole.guard.ui.emitInfo
import com.foxhole.guard.ui.importProfileRaw
import com.foxhole.guard.ui.isReady
import com.foxhole.guard.ui.onPasteFromClipboard
import com.foxhole.guard.ui.requests
import com.foxhole.guard.ui.subscriptionQrProfileIdOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class CliQrExport(
    val name: String,
    val text: String,
)

@Composable
internal fun CliProfileTransferRow(
    viewModel: HomeViewModel,
    selection: ProfilesExportSelectionState,
    onSelectionCleared: () -> Unit,
    onInteraction: () -> Unit = {},
) {
    val colors = LocalCliColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val transferState = remember { CliProfileTransferState() }
    val exportMode = selection.isReady()
    val subscriptionQrProfileId = selection.subscriptionQrProfileIdOrNull()
    val importLauncher = rememberCliImportLauncher(viewModel)
    val jsonLauncher = rememberCliSingleExportLauncher("application/json", selection, viewModel, onSelectionCleared)
    val textLauncher = rememberCliSingleExportLauncher("text/plain", selection, viewModel, onSelectionCleared)
    val treeLauncher = rememberCliTreeExportLauncher(selection, viewModel, onSelectionCleared)
    val launchers = CliTransferLaunchers(
        importFile = { importLauncher.launch(PROFILE_IMPORT_MIME_TYPES) },
        exportJson = jsonLauncher::launch,
        exportText = textLauncher::launch,
        exportTree = { treeLauncher.launch(null) },
    )
    val runExport: CliRunExport = { block ->
        launchResolvedExports(viewModel, selection, transferState, scope, context, block)
    }
    val actions = CliTransferActions(
        file = {
            onInteraction()
            handleFileTransfer(exportMode, launchers, runExport)
        },
        qr = {
            onInteraction()
            handleQrTransfer(
                exportMode = exportMode,
                subscriptionQrProfileId = subscriptionQrProfileId,
                state = transferState,
                viewModel = viewModel,
                scope = scope,
            )
        },
        clipboard = {
            onInteraction()
            handleClipboardTransfer(exportMode, viewModel, context, onSelectionCleared, runExport)
        },
    )
    CliProfileTransferControls(
        exportMode = exportMode,
        subscriptionQrReady = subscriptionQrProfileId != null,
        busy = transferState.exportBusy,
        buttonColor = if (exportMode) colors.info else colors.accent,
        actions = actions,
    )
    CliProfileTransferOverlays(viewModel, transferState)
}

private typealias CliRunExport = (suspend (List<CliProfileConfigExport>) -> Unit) -> Unit

private class CliProfileTransferState {
    var qrScannerVisible by mutableStateOf(false)
    var qrExport by mutableStateOf<CliQrExport?>(null)
    var exportBusy by mutableStateOf(false)
}

private data class CliTransferLaunchers(
    val importFile: () -> Unit,
    val exportJson: (String) -> Unit,
    val exportText: (String) -> Unit,
    val exportTree: () -> Unit,
)

private data class CliTransferActions(
    val file: () -> Unit,
    val qr: () -> Unit,
    val clipboard: () -> Unit,
)

@Composable
private fun rememberCliImportLauncher(
    viewModel: HomeViewModel,
): ManagedActivityResultLauncher<Array<String>, Uri?> {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    return rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.use { stream ->
                            stream.readLocalProfileImportUtf8Capped()
                        }.orEmpty()
                    }
                }.onSuccess(viewModel::importProfileRaw)
                    .onFailure { viewModel.importProfileRaw("") }
            }
        }
    }
}

private suspend fun resolveExportsForSaf(
    viewModel: HomeViewModel,
    selection: ProfilesExportSelectionState,
): List<CliProfileConfigExport> = try {
    viewModel.cliResolveExportConfigs(selection.requests())
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: RuntimeException) {
    emptyList()
} catch (_: java.io.IOException) {
    emptyList()
}

@Composable
private fun rememberCliSingleExportLauncher(
    mimeType: String,
    selection: ProfilesExportSelectionState,
    viewModel: HomeViewModel,
    onSelectionCleared: () -> Unit,
): ManagedActivityResultLauncher<String, Uri?> {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    return rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(mimeType)) { uri ->
        if (uri != null) {
            scope.launch {
                val savedName = resolveExportsForSaf(viewModel, selection)
                    .singleOrNull()
                    ?.takeIf { cliWriteExportToUri(context.contentResolver, uri, it.joinedConfigs()) }
                    ?.fileName
                if (savedName != null) {
                    viewModel.emitInfo(resources.getString(R.string.cli_prof_exp_saved, savedName))
                    onSelectionCleared()
                } else {
                    viewModel.emitError(resources.getString(R.string.cli_prof_exp_failed))
                }
            }
        }
    }
}

@Composable
private fun rememberCliTreeExportLauncher(
    selection: ProfilesExportSelectionState,
    viewModel: HomeViewModel,
    onSelectionCleared: () -> Unit,
): ManagedActivityResultLauncher<Uri?, Uri?> {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    return rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            scope.launch {
                val exports = resolveExportsForSaf(viewModel, selection)
                val written =
                    if (exports.isEmpty()) 0 else cliWriteExportsToTree(context.contentResolver, uri, exports)
                if (written > 0) {
                    viewModel.emitInfo(
                        resources.getQuantityString(R.plurals.cli_prof_exp_saved_many, written, written),
                    )
                    onSelectionCleared()
                } else {
                    viewModel.emitError(resources.getString(R.string.cli_prof_exp_failed))
                }
            }
        }
    }
}

private fun launchResolvedExports(
    viewModel: HomeViewModel,
    selection: ProfilesExportSelectionState,
    state: CliProfileTransferState,
    scope: CoroutineScope,
    context: Context,
    block: suspend (List<CliProfileConfigExport>) -> Unit,
) {
    if (state.exportBusy) return
    state.exportBusy = true
    scope.launch {
        try {
            val exports = resolveExportsForSaf(viewModel, selection)
            if (exports.isEmpty()) {
                viewModel.emitError(context.getString(R.string.cli_prof_exp_failed))
            } else {
                block(exports)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: RuntimeException) {
            viewModel.emitError(context.getString(R.string.cli_prof_exp_failed))
        } catch (_: java.io.IOException) {
            viewModel.emitError(context.getString(R.string.cli_prof_exp_failed))
        } finally {
            state.exportBusy = false
        }
    }
}

private fun handleFileTransfer(
    exportMode: Boolean,
    launchers: CliTransferLaunchers,
    runExport: CliRunExport,
) {
    if (!exportMode) {
        launchers.importFile()
        return
    }
    runExport { exports ->
        val export = exports.singleOrNull()
        when {
            export == null -> launchers.exportTree()
            export.fileExtension == "json" -> launchers.exportJson(export.fileName)
            else -> launchers.exportText(export.fileName)
        }
    }
}

private fun handleQrTransfer(
    exportMode: Boolean,
    subscriptionQrProfileId: Long?,
    state: CliProfileTransferState,
    viewModel: HomeViewModel,
    scope: CoroutineScope,
) {
    if (!exportMode) {
        state.qrScannerVisible = true
        return
    }
    if (subscriptionQrProfileId == null) return
    launchSubscriptionQrExport(viewModel, subscriptionQrProfileId, state, scope)
}

private fun launchSubscriptionQrExport(
    viewModel: HomeViewModel,
    profileId: Long,
    state: CliProfileTransferState,
    scope: CoroutineScope,
) {
    if (state.exportBusy) return
    state.exportBusy = true
    scope.launch {
        try {
            viewModel.resolveSubscriptionQrExport(profileId)?.let { subscriptionQr ->
                state.qrExport = subscriptionQr
            }
        } finally {
            state.exportBusy = false
        }
    }
}

private suspend fun HomeViewModel.resolveSubscriptionQrExport(profileId: Long): CliQrExport? {
    val repository = container.profileRepository
    val profile = repository.getProfile(profileId)
        ?.takeIf { candidate -> candidate.sourceType == ProfileSourceType.SUBSCRIPTION_URL }
        ?: return null
    val subscriptionUrl =
        runCatching { repository.secretStore.read(profile.secretRef)?.subscriptionUrl }
            .getOrNull()
            ?.trim()
            ?.takeIf(String::isNotEmpty)
            ?: return null
    return CliQrExport(name = profile.name, text = subscriptionUrl)
}

private fun handleClipboardTransfer(
    exportMode: Boolean,
    viewModel: HomeViewModel,
    context: Context,
    onSelectionCleared: () -> Unit,
    runExport: CliRunExport,
) {
    if (!exportMode) {
        viewModel.onPasteFromClipboard()
        return
    }
    runExport { exports ->
        if (cliCopyConfigsToClipboard(context, exports)) {
            viewModel.emitInfo(context.getString(R.string.cli_prof_exp_copied))
            onSelectionCleared()
        } else {
            viewModel.emitError(context.getString(R.string.cli_prof_exp_failed))
        }
    }
}

@Composable
private fun CliProfileTransferControls(
    exportMode: Boolean,
    subscriptionQrReady: Boolean,
    busy: Boolean,
    buttonColor: Color,
    actions: CliTransferActions,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        CliProfileTransferButtons(
            exportMode = exportMode,
            subscriptionQrReady = subscriptionQrReady,
            busy = busy,
            buttonColor = buttonColor,
            actions = actions,
        )
    }
}

@Composable
private fun CliProfileTransferButtons(
    exportMode: Boolean,
    subscriptionQrReady: Boolean,
    busy: Boolean,
    buttonColor: Color,
    actions: CliTransferActions,
) {
    val directionIcon = if (exportMode) R.drawable.lin_export else R.drawable.lin_import
    if (!exportMode) {
        Column(verticalArrangement = Arrangement.spacedBy(CliSpacing.sm)) {
            CliButton(
                label = stringResource(R.string.cli_prof_imp_qr),
                icon = R.drawable.lin_qr,
                color = buttonColor,
                enabled = !busy,
                onClick = actions.qr,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(CliSpacing.sm),
            ) {
                CliButton(
                    label = stringResource(R.string.cli_prof_imp_file),
                    icon = directionIcon,
                    color = buttonColor,
                    enabled = !busy,
                    onClick = actions.file,
                    modifier = Modifier.weight(1f),
                )
                CliButton(
                    label = stringResource(R.string.cli_prof_imp_clip),
                    icon = R.drawable.lin_copy,
                    color = buttonColor,
                    enabled = !busy,
                    onClick = actions.clipboard,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        return
    }

    val qrReady = subscriptionQrReady
    Column(verticalArrangement = Arrangement.spacedBy(CliSpacing.sm)) {
        CliButton(
            label = stringResource(
                if (qrReady) R.string.cli_prof_exp_qr else R.string.cli_prof_exp_qr_pick_one,
            ),
            icon = R.drawable.lin_qr,
            color = if (qrReady) buttonColor else LocalCliColors.current.faint,
            enabled = !busy && qrReady,
            onClick = actions.qr,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(CliSpacing.sm),
        ) {
            CliButton(
                label = stringResource(R.string.cli_prof_exp_file),
                icon = directionIcon,
                color = buttonColor,
                enabled = !busy,
                onClick = actions.file,
                modifier = Modifier.weight(1f),
            )
            CliButton(
                label = stringResource(R.string.cli_prof_exp_clip),
                icon = R.drawable.lin_copy,
                color = buttonColor,
                enabled = !busy,
                onClick = actions.clipboard,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun CliProfileTransferOverlays(viewModel: HomeViewModel, state: CliProfileTransferState) {
    if (state.qrScannerVisible) {
        CliQrScannerOverlay(
            title = stringResource(R.string.scan_qr_code),
            onDismiss = { state.qrScannerVisible = false },
            onQrDetected = { value ->
                state.qrScannerVisible = false
                viewModel.importProfileRaw(value)
            },
        )
    }
    state.qrExport?.let { export ->
        CliQrExportOverlay(export = export, onDismiss = { state.qrExport = null })
    }
}

private val PROFILE_IMPORT_MIME_TYPES = arrayOf(
    "application/json",
    "text/plain",
    "text/*",
    "application/octet-stream",
)

@Composable
private fun CliQrExportOverlay(
    export: CliQrExport,
    onDismiss: () -> Unit,
) {
    val colors = LocalCliColors.current
    var qrGenerated by remember(export.text) { mutableStateOf(false) }
    var qrBitmap by remember(export.text) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(export.text) {
        qrBitmap = withContext(Dispatchers.Default) {
            cliGenerateQrBitmap(export.text, QR_EXPORT_SIZE_PX)
        }
        qrGenerated = true
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties =
        DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            decorFitsSystemWindows = true,
        ),
    ) {
        CliTopNoticeHost()
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(cliModalSurfaceColor(LocalCliPanelAppearance.current, colors.panel))
                .padding(CliSpacing.lg),
            contentAlignment = Alignment.Center,
        ) {
            CliPanel(
                icon = R.drawable.lin_qr,
                title = stringResource(R.string.cli_prof_exp_qr_title),
                titleColor = colors.fg,
                background = cliModalSurfaceColor(LocalCliPanelAppearance.current, Color.Unspecified),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState())) {
                    Text(
                        text = export.name,
                        style = CliType.body,
                        color = colors.fg,
                        maxLines = 1,
                    )
                    Spacer(modifier = Modifier.height(CliSpacing.sm))
                    val bitmap = qrBitmap
                    when {
                        bitmap != null ->
                            Image(
                                bitmap = bitmap.asImageBitmap(),
                                contentDescription = stringResource(R.string.cli_prof_exp_qr_title),
                                filterQuality = FilterQuality.None,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(1f)
                                    .background(Color.White)
                                    .padding(CliSpacing.md),
                            )
                        qrGenerated ->
                            CliElbowLine(
                                text = stringResource(R.string.cli_prof_exp_qr_too_big),
                                color = colors.err,
                            )
                        else ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CliSpinner()
                                Text(text = " …", style = CliType.small, color = colors.dim)
                            }
                    }
                }
                Spacer(modifier = Modifier.height(CliSpacing.sm))
                CliModalCloseButton(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

private const val QR_EXPORT_SIZE_PX = 768
