package com.sahiljadhav.pdfstudio.ui.tool

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sahiljadhav.pdfstudio.R
import com.sahiljadhav.pdfstudio.engine.core.ProgressInfo
import com.sahiljadhav.pdfstudio.ui.components.AppButton
import com.sahiljadhav.pdfstudio.ui.components.AppIcon
import com.sahiljadhav.pdfstudio.ui.components.MessagePanel
import com.sahiljadhav.pdfstudio.ui.components.ProgressPanel
import com.sahiljadhav.pdfstudio.util.OutputActions
import com.sahiljadhav.pdfstudio.util.formatBytes

internal data class PreviewRequest(
    val items: List<PageItem>,
    val start: Int
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolScreen(
    onBack: () -> Unit,
    vm: ToolViewModel = viewModel()
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val tool = vm.tool

    var preview by remember { mutableStateOf<PreviewRequest?>(null) }
    var pendingSave by remember { mutableStateOf<java.io.File?>(null) }
    var pendingSaveAll by remember { mutableStateOf<List<java.io.File>>(emptyList()) }

    LaunchedEffect(Unit) {
        vm.messages.collect {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
        }
    }

    val pickOne = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) vm.onFilesPicked(listOf(uri))
    }

    val pickMany = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        vm.onFilesPicked(uris)
    }

    val saveOne = rememberLauncherForActivityResult(
        com.sahiljadhav.pdfstudio.util.CreateTypedDocument()
    ) { uri: Uri? ->
        val f = pendingSave

        if (uri != null && f != null) {
            vm.saveTo(f, uri)
        }

        pendingSave = null
    }

    val saveFolder = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            vm.saveAllTo(pendingSaveAll, uri)
        }
    }

    fun pick(multi: Boolean) {
        val types = tool.input.mimeTypes

        if (multi) {
            pickMany.launch(types)
        } else {
            pickOne.launch(types)
        }
    }

    val busy =
        state.phase is Phase.Working ||
            state.phase is Phase.Importing

    BackHandler(enabled = busy) {
        vm.cancel()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        tool.title,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                navigationIcon = {
                    Box(
                        Modifier
                            .padding(start = 8.dp)
                            .size(40.dp)
                            .clickable {
                                if (busy) vm.cancel() else onBack()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        AppIcon(
                            R.drawable.ic_back,
                            Modifier.size(24.dp)
                        )
                    }
                }
            )
        }
    ) { padding ->
        Box(
            Modifier
                .padding(padding)
                .fillMaxSize()
        ) {
            when (val phase = state.phase) {
                is Phase.Importing -> {
                    ProgressPanel(
                        "Reading ${phase.name}",
                        ProgressInfo(
                            "Copying into a private workspace",
                            phase.fraction
                        ),
                        onCancel = vm::cancel,
                        modifier = Modifier.align(Alignment.Center)
                    )
                }

                is Phase.Working -> {
                    ProgressPanel(
                        workingTitle(tool),
                        phase.info,
                        onCancel = vm::cancel,
                        modifier = Modifier.align(Alignment.Center)
                    )
                }

                is Phase.Failed -> {
                    MessagePanel(
                        phase.message.title,
                        phase.message.message,
                        "Back",
                        vm::dismissError,
                        modifier = Modifier.align(Alignment.Center),
                        technical = phase.message.technical.take(300)
                    )
                }

                is Phase.Done -> {
                    ResultPanel(
                        result = phase.result,
                        onOpen = {
                            OutputActions.open(context, it)
                        },
                        onShare = {
                            OutputActions.share(context, it)
                        },
                        onSave = {
                            pendingSave = it
                            saveOne.launch(com.sahiljadhav.pdfstudio.util.SaveRequest.forFile(it))
                        },
                        onSaveAll = {
                            pendingSaveAll = it
                            saveFolder.launch(null)
                        },
                        onEditAgain = vm::backToEditing,
                        onStartOver = vm::startOver
                    )
                }

                Phase.Idle -> {
                    if (state.sources.isEmpty()) {
                        PickPrompt(tool, state.notices) {
                            pick(tool.multiFile)
                        }
                    } else {
                        Editor(
                            vm,
                            state,
                            onPick = {
                                pick(tool.multiFile || tool == Tool.ORGANIZE)
                            },
                            onPreview = {
                                preview = it
                            }
                        )
                    }
                }
            }

            state.passwordRequest?.let {
                PasswordDialog(it, vm::submitPassword)
            }

            preview?.let {
                PagePreviewDialog(vm, it.items, it.start) {
                    preview = null
                }
            }
        }
    }
}

private fun workingTitle(tool: Tool): String = when (tool) {
    Tool.MERGE -> "Merging PDFs…"
    Tool.SPLIT -> "Splitting PDF…"
    Tool.REMOVE_PAGES -> "Removing pages…"
    Tool.EXTRACT_PAGES -> "Extracting pages…"
    Tool.ORGANIZE -> "Building your PDF…"
    Tool.ROTATE -> "Rotating pages…"
    else -> tool.title
}

@Composable
internal fun Notices(notices: List<String>) {
    notices.forEach {
        Card(
            Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer
            )
        ) {
            Text(
                it,
                Modifier.padding(12.dp),
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
private fun PickPrompt(
    tool: Tool,
    notices: List<String>,
    onPick: () -> Unit
) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Notices(notices)

        AppIcon(
            tool.icon,
            Modifier.size(64.dp),
            tint = MaterialTheme.colorScheme.primary
        )

        Spacer(Modifier.height(16.dp))

        Text(
            tool.subtitle,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium
        )

        Spacer(Modifier.height(8.dp))

        Text(
            "Everything stays on this device. No upload, no account.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(Modifier.height(24.dp))

        val noun = when (tool.input) {
            InputKind.IMAGES -> "images"
            InputKind.WORD -> "Word file"
            InputKind.POWERPOINT -> "PowerPoint file"
            InputKind.EXCEL -> "Excel file"
            InputKind.HTML -> "HTML file"
            InputKind.PDF_MULTI -> "PDFs"
            else -> "PDF"
        }

        AppButton(
            "Select $noun",
            onPick,
            icon = R.drawable.ic_add
        )
    }
}

@Composable
private fun Editor(
    vm: ToolViewModel,
    state: ToolUiState,
    onPick: () -> Unit,
    onPreview: (PreviewRequest) -> Unit
) {
    val tool = vm.tool

    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        if (
            !(tool == Tool.JPG_TO_PDF ||
                tool.usesPageGrid ||
                tool == Tool.SPLIT ||
                tool == Tool.MERGE)
        ) {
            ConfigEditor(
                vm,
                state,
                onPick,
                onPreview,
                Modifier.weight(1f)
            )
            return@Column
        }

        Notices(state.notices)

        when {
            tool == Tool.MERGE -> {
                Text(
                    "${state.sources.size} file(s) · ${state.sources.sumOf { it.pageCount }} pages · long-press and drag to reorder",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(Modifier.height(8.dp))

                MergeList(
                    vm,
                    state.sources,
                    vm::moveSource,
                    vm::removeSource,
                    onPreview = { s ->
                        onPreview(
                            PreviewRequest(
                                (0 until s.pageCount).map {
                                    PageItem(it.toLong(), s.id, it)
                                },
                                0
                            )
                        )
                    },
                    modifier = Modifier.weight(1f)
                )

                BottomBar {
                    AppButton(
                        "Add PDFs",
                        onPick,
                        outlined = true,
                        icon = R.drawable.ic_add,
                        modifier = Modifier.weight(1f)
                    )

                    AppButton(
                        "Merge ${state.sources.size}",
                        { vm.execute() },
                        enabled = state.sources.size >= 2,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            tool == Tool.SPLIT -> {
                SplitEditor(
                    vm,
                    state,
                    onPick,
                    onPreview,
                    Modifier.weight(1f)
                )
            }

            tool == Tool.JPG_TO_PDF -> {
                ImageListEditor(
                    vm,
                    state,
                    onPick,
                    Modifier.weight(1f)
                )
            }

            tool.usesPageGrid -> {
                PageToolEditor(
                    vm,
                    state,
                    onPick,
                    onPreview,
                    Modifier.weight(1f)
                )
            }

            else -> {
                ConfigEditor(
                    vm,
                    state,
                    onPick,
                    onPreview,
                    Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
internal fun BottomBar(
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

@Composable
private fun SplitEditor(
    vm: ToolViewModel,
    state: ToolUiState,
    onPick: () -> Unit,
    onPreview: (PreviewRequest) -> Unit,
    modifier: Modifier
) {
    val src = state.sources.first()
    val plan = state.splitPlan()

    Column(modifier.verticalScroll(rememberScrollState())) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PageThumbnail(
                vm,
                src.id,
                0,
                0,
                Modifier
                    .width(64.dp)
                    .height(88.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable {
                        onPreview(
                            PreviewRequest(
                                (0 until src.pageCount).map {
                                    PageItem(it.toLong(), src.id, it)
                                },
                                0
                            )
                        )
                    },
                widthPx = 220
            )

            Spacer(Modifier.width(12.dp))

            Column(Modifier.weight(1f)) {
                Text(
                    src.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2
                )

                Text(
                    "${src.pageCount} pages · ${formatBytes(src.sizeBytes)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            TextButton(onClick = onPick) {
                Text("Change")
            }
        }

        Spacer(Modifier.height(16.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                state.splitMode == SplitModeUi.RANGES,
                { vm.setSplitMode(SplitModeUi.RANGES) },
                { Text("Ranges") }
            )

            FilterChip(
                state.splitMode == SplitModeUi.EVERY_PAGE,
                { vm.setSplitMode(SplitModeUi.EVERY_PAGE) },
                { Text("Every page") }
            )

            FilterChip(
                state.splitMode == SplitModeUi.EVERY_N,
                { vm.setSplitMode(SplitModeUi.EVERY_N) },
                { Text("Every N") }
            )
        }

        Spacer(Modifier.height(12.dp))

        when (state.splitMode) {
            SplitModeUi.RANGES -> {
                OutlinedTextField(
                    value = state.rangeText,
                    onValueChange = vm::setRangeText,
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                    label = {
                        Text("Page ranges (one per line or comma-separated)")
                    },
                    placeholder = {
                        Text("1-3\n4-8\n9-12")
                    },
                    isError = plan is SplitPlanResult.Invalid &&
                        state.rangeText.isNotBlank()
                )
            }

            SplitModeUi.EVERY_N -> {
                OutlinedTextField(
                    value = state.everyN,
                    onValueChange = vm::setEveryN,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Pages per file") },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number
                    )
                )
            }

            SplitModeUi.EVERY_PAGE -> {
                Text(
                    "Creates one PDF for each of the ${src.pageCount} pages.",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        when (plan) {
            is SplitPlanResult.Invalid -> {
                if (
                    state.splitMode != SplitModeUi.RANGES ||
                    state.rangeText.isNotBlank()
                ) {
                    Text(
                        plan.message,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }

            is SplitPlanResult.Ok -> {
                Text(
                    "${plan.ranges.size} file(s) will be created",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )

                plan.ranges.take(30).forEachIndexed { i, r ->
                    Text(
                        "Part ${i + 1}: pages ${r.label} (${r.size})",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (plan.ranges.size > 30) {
                    Text(
                        "…and ${plan.ranges.size - 30} more",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        AppButton(
            "Split PDF",
            { vm.execute() },
            enabled = plan is SplitPlanResult.Ok,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun PageToolEditor(
    vm: ToolViewModel,
    state: ToolUiState,
    onPick: () -> Unit,
    onPreview: (PreviewRequest) -> Unit,
    modifier: Modifier
) {
    val tool = vm.tool
    val selCount = state.selected.size

    val hint = when (tool) {
        Tool.REMOVE_PAGES -> "Tap the pages you want to remove"
        Tool.EXTRACT_PAGES -> "Tap the pages to keep in the new PDF"
        Tool.ROTATE -> "Tap pages to rotate (none selected = all pages)"
        else -> "Tap to select · long-press and drag to reorder"
    }

    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Text(
                    "${state.pages.size} pages · $selCount selected",
                    style = MaterialTheme.typography.labelMedium
                )
            }

            TextButton(
                onClick = {
                    if (selCount == state.pages.size) {
                        vm.clearSelection()
                    } else {
                        vm.selectAll()
                    }
                }
            ) {
                Text(
                    if (selCount == state.pages.size && selCount > 0) {
                        "Clear"
                    } else {
                        "Select all"
                    }
                )
            }
        }

        Spacer(Modifier.height(6.dp))

        PageGrid(
            vm = vm,
            pages = state.pages,
            selected = state.selected,
            multiSource = state.sources.size > 1,
            reorderable = tool == Tool.ORGANIZE,
            onToggle = vm::toggleSelect,
            onMove = vm::movePage,
            onPreview = { index ->
                onPreview(PreviewRequest(state.pages, index))
            },
            modifier = Modifier.weight(1f)
        )

        when (tool) {
            Tool.ORGANIZE -> {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    ToolbarIcon(R.drawable.ic_rotate_left, selCount > 0) {
                        vm.rotateSelected(-90)
                    }

                    ToolbarIcon(R.drawable.ic_rotate_right, selCount > 0) {
                        vm.rotateSelected(90)
                    }

                    ToolbarIcon(R.drawable.ic_left, selCount > 0) {
                        vm.moveSelected(-1)
                    }

                    ToolbarIcon(R.drawable.ic_right, selCount > 0) {
                        vm.moveSelected(1)
                    }

                    ToolbarIcon(R.drawable.ic_duplicate, selCount > 0) {
                        vm.duplicateSelected()
                    }

                    ToolbarIcon(R.drawable.ic_delete, selCount > 0) {
                        vm.deleteSelected()
                    }
                }

                BottomBar {
                    AppButton(
                        "Insert PDF",
                        onPick,
                        outlined = true,
                        icon = R.drawable.ic_add,
                        modifier = Modifier.weight(1f)
                    )

                    if (selCount > 0) {
                        AppButton(
                            "Save selected",
                            { vm.execute(selectedOnly = true) },
                            outlined = true,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    AppButton(
                        "Save PDF",
                        { vm.execute() },
                        enabled = state.pages.isNotEmpty(),
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Tool.ROTATE -> {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    ToolbarIcon(R.drawable.ic_rotate_left, true) {
                        vm.rotateSelected(-90)
                    }

                    ToolbarIcon(R.drawable.ic_rotate_right, true) {
                        vm.rotateSelected(90)
                    }
                }

                BottomBar {
                    AppButton(
                        "Choose another",
                        onPick,
                        outlined = true,
                        modifier = Modifier.weight(1f)
                    )

                    AppButton(
                        "Apply rotation",
                        { vm.execute() },
                        enabled = state.pages.any { it.rotation != 0 },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Tool.REMOVE_PAGES -> {
                BottomBar {
                    AppButton(
                        "Choose another",
                        onPick,
                        outlined = true,
                        modifier = Modifier.weight(1f)
                    )

                    AppButton(
                        "Remove $selCount",
                        { vm.execute() },
                        enabled = selCount in 1 until state.pages.size,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            else -> {
                BottomBar {
                    AppButton(
                        "Choose another",
                        onPick,
                        outlined = true,
                        modifier = Modifier.weight(1f)
                    )

                    AppButton(
                        "Extract $selCount",
                        { vm.execute() },
                        enabled = selCount > 0,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun ToolbarIcon(
    icon: Int,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Box(
        Modifier
            .size(48.dp)
            .clickable(
                enabled = enabled,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        AppIcon(
            icon,
            Modifier.size(26.dp),
            tint = if (enabled) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        )
    }
}

@Composable
private fun PasswordDialog(
    req: PasswordRequest,
    onSubmit: (String?) -> Unit
) {
    var text by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = {
            onSubmit(null)
        },
        title = {
            Text("Password required")
        },
        text = {
            Column {
                Text(
                    "\"${req.fileName}\" is protected." +
                        if (req.wrong) {
                            " The previous password was not correct."
                        } else {
                            ""
                        }
                )

                Spacer(Modifier.height(12.dp))

                OutlinedTextField(
                    text,
                    { text = it },
                    singleLine = true,
                    label = { Text("Password") },
                    visualTransformation = PasswordVisualTransformation()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSubmit(text) }) {
                Text("Unlock")
            }
        },
        dismissButton = {
            TextButton(onClick = { onSubmit(null) }) {
                Text("Skip file")
            }
        }
    )
}
