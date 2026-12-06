package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Preview
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.Preview
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.model.StudioDestination
import com.example.model.TranslationStatus
import com.example.security.configureAppCheck
import com.example.ui.components.LanguageGlossaryCard
import com.example.ui.components.PreservationRulesCard
import com.example.ui.components.PreviewStudioPane
import com.example.ui.components.TranslationProgressLogCard
import com.example.ui.components.UploadPdfCard
import com.example.ui.scanner.ScannerModalDialog
import com.example.ui.theme.PdfTranslatorTheme
import com.example.ui.theme.StudioIndigoDeep
import com.example.ui.theme.StudioTeal
import com.example.viewmodel.TranslatorViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure Firebase App Check with launch intent before UI or ViewModels
        configureAppCheck(this, intent)

        enableEdgeToEdge()
        setContent {
            PdfTranslatorTheme {
                PdfTranslatorApp()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfTranslatorApp(
    viewModel: TranslatorViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    val openPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.loadPdfFromUri(uri)
        }
    }

    val savePdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        if (uri != null) {
            viewModel.copyExportedPdfToUri(uri)
        }
    }

    LaunchedEffect(state.userMessage) {
        val msg = state.userMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeUserMessage()
        }
    }

    val launchPdfPicker = {
        openPdfLauncher.launch(arrayOf("application/pdf"))
    }

    val launchSaveExportedPdf = {
        val suggestedName = state.exportedPdfFile?.name ?: "Translated_Document.pdf"
        savePdfLauncher.launch(suggestedName)
    }

    val launchShareExportedPdf = {
        val file = state.exportedPdfFile
        if (file != null && file.exists()) {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(shareIntent, "Bagikan PDF Terjemahan"))
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isWideScreen = maxWidth >= 840.dp

        if (!isWideScreen && state.activeDestination == StudioDestination.PREVIEW) {
            BackHandler {
                viewModel.setDestination(StudioDestination.SETUP)
            }
        }

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    ),
                    title = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        Brush.linearGradient(
                                            colors = listOf(StudioIndigoDeep, StudioTeal)
                                        )
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Translate,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Column {
                                Text(
                                    text = "PDF Layout Translator",
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "Studio Terjemahan Presisi • Gemini AI",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    },
                    actions = {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
                            onClick = { viewModel.openScanner() },
                            modifier = Modifier
                                .padding(end = 12.dp)
                                .testTag("topbar_scan_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DocumentScanner,
                                    contentDescription = "Buka scanner dokumen",
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "Scan",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                    }
                )
            },
            bottomBar = {
                if (!isWideScreen) {
                    NavigationBar {
                        NavigationBarItem(
                            selected = state.activeDestination == StudioDestination.SETUP,
                            onClick = { viewModel.setDestination(StudioDestination.SETUP) },
                            icon = {
                                Icon(
                                    imageVector = if (state.activeDestination == StudioDestination.SETUP)
                                        Icons.Filled.Tune else Icons.Outlined.Tune,
                                    contentDescription = "Pengaturan Studio"
                                )
                            },
                            label = { Text(StudioDestination.SETUP.label) },
                            modifier = Modifier.testTag("nav_studio_tab")
                        )
                        NavigationBarItem(
                            selected = state.activeDestination == StudioDestination.PREVIEW,
                            onClick = { viewModel.setDestination(StudioDestination.PREVIEW) },
                            icon = {
                                BadgedBox(
                                    badge = {
                                        if (state.translatedPageCount > 0) {
                                            Badge {
                                                Text("${state.translatedPageCount}")
                                            }
                                        }
                                    }
                                ) {
                                    Icon(
                                        imageVector = if (state.activeDestination == StudioDestination.PREVIEW)
                                            Icons.Filled.Preview else Icons.Outlined.Preview,
                                        contentDescription = "Pratinjau Dokumen"
                                    )
                                }
                            },
                            label = { Text(StudioDestination.PREVIEW.label) },
                            modifier = Modifier.testTag("nav_preview_tab")
                        )
                    }
                }
            }
        ) { innerPadding ->
            val isTranslating = state.translationStatus is TranslationStatus.Translating
            val isLoadingDoc = state.translationStatus is TranslationStatus.LoadingDocument

            if (isWideScreen) {
                // Tablet / Expanded Canonical Two-Pane Studio
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .weight(0.38f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        UploadPdfCard(
                            loadedDocument = state.loadedDocument,
                            isLoadingDocument = isLoadingDoc,
                            isTranslating = isTranslating,
                            onPickPdf = launchPdfPicker,
                            onOpenScanner = { viewModel.openScanner() },
                            onLoadSamplePdf = { viewModel.loadSamplePdf() },
                            onRemoveDocument = { viewModel.removeDocument() }
                        )
                        LanguageGlossaryCard(
                            sourceLanguage = state.sourceLanguage,
                            targetLanguage = state.targetLanguage,
                            glossaryText = state.glossaryText,
                            onSourceLanguageChange = viewModel::updateSourceLanguage,
                            onTargetLanguageChange = viewModel::updateTargetLanguage,
                            onGlossaryTextChange = viewModel::updateGlossaryText
                        )
                        PreservationRulesCard(
                            preserveNouns = state.preserveNouns,
                            preserveLayout = state.preserveLayout,
                            preserveTypography = state.preserveTypography,
                            canTranslate = state.loadedDocument != null,
                            isTranslating = isTranslating,
                            onPreserveNounsChange = viewModel::setPreserveNouns,
                            onPreserveLayoutChange = viewModel::setPreserveLayout,
                            onPreserveTypographyChange = viewModel::setPreserveTypography,
                            onTranslateClick = { viewModel.translateDocument() }
                        )
                        TranslationProgressLogCard(
                            status = state.translationStatus,
                            logs = state.logs,
                            onCancelTranslation = { viewModel.cancelTranslation() }
                        )
                    }

                    Box(
                        modifier = Modifier
                            .weight(0.62f)
                            .fillMaxHeight()
                    ) {
                        PreviewStudioPane(
                            loadedDocument = state.loadedDocument,
                            currentPageIndex = state.currentPageIndex,
                            originalBitmap = state.originalPageBitmap,
                            translatedBitmap = state.translatedPageBitmap,
                            preservedNouns = state.preservedNouns,
                            previewMode = state.previewMode,
                            zoomScale = state.zoomScale,
                            translationStatus = state.translationStatus,
                            exportedPdfFile = state.exportedPdfFile,
                            onPreviewModeChange = viewModel::setPreviewMode,
                            onPrevPage = { viewModel.goToPage(state.currentPageIndex - 1) },
                            onNextPage = { viewModel.goToPage(state.currentPageIndex + 1) },
                            onZoomIn = viewModel::zoomIn,
                            onZoomOut = viewModel::zoomOut,
                            onDownloadPdf = launchSaveExportedPdf,
                            onSharePdf = launchShareExportedPdf,
                            onLoadSamplePdf = { viewModel.loadSamplePdf() },
                            onTranslateClick = { viewModel.translateDocument() }
                        )
                    }
                }
            } else {
                // Compact Mobile Single-Pane with Bottom Navigation
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    when (state.activeDestination) {
                        StudioDestination.SETUP -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                UploadPdfCard(
                                    loadedDocument = state.loadedDocument,
                                    isLoadingDocument = isLoadingDoc,
                                    isTranslating = isTranslating,
                                    onPickPdf = launchPdfPicker,
                                    onOpenScanner = { viewModel.openScanner() },
                                    onLoadSamplePdf = { viewModel.loadSamplePdf() },
                                    onRemoveDocument = { viewModel.removeDocument() }
                                )
                                LanguageGlossaryCard(
                                    sourceLanguage = state.sourceLanguage,
                                    targetLanguage = state.targetLanguage,
                                    glossaryText = state.glossaryText,
                                    onSourceLanguageChange = viewModel::updateSourceLanguage,
                                    onTargetLanguageChange = viewModel::updateTargetLanguage,
                                    onGlossaryTextChange = viewModel::updateGlossaryText
                                )
                                PreservationRulesCard(
                                    preserveNouns = state.preserveNouns,
                                    preserveLayout = state.preserveLayout,
                                    preserveTypography = state.preserveTypography,
                                    canTranslate = state.loadedDocument != null,
                                    isTranslating = isTranslating,
                                    onPreserveNounsChange = viewModel::setPreserveNouns,
                                    onPreserveLayoutChange = viewModel::setPreserveLayout,
                                    onPreserveTypographyChange = viewModel::setPreserveTypography,
                                    onTranslateClick = { viewModel.translateDocument() }
                                )
                                TranslationProgressLogCard(
                                    status = state.translationStatus,
                                    logs = state.logs,
                                    onCancelTranslation = { viewModel.cancelTranslation() }
                                )
                                Spacer(modifier = Modifier.size(8.dp))
                            }
                        }

                        StudioDestination.PREVIEW -> {
                            Column(
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                if (state.translationStatus is TranslationStatus.Translating ||
                                    state.translationStatus is TranslationStatus.Error
                                ) {
                                    TranslationProgressLogCard(
                                        status = state.translationStatus,
                                        logs = state.logs,
                                        onCancelTranslation = { viewModel.cancelTranslation() }
                                    )
                                }
                                Box(modifier = Modifier.weight(1f)) {
                                    PreviewStudioPane(
                                        loadedDocument = state.loadedDocument,
                                        currentPageIndex = state.currentPageIndex,
                                        originalBitmap = state.originalPageBitmap,
                                        translatedBitmap = state.translatedPageBitmap,
                                        preservedNouns = state.preservedNouns,
                                        previewMode = state.previewMode,
                                        zoomScale = state.zoomScale,
                                        translationStatus = state.translationStatus,
                                        exportedPdfFile = state.exportedPdfFile,
                                        onPreviewModeChange = viewModel::setPreviewMode,
                                        onPrevPage = { viewModel.goToPage(state.currentPageIndex - 1) },
                                        onNextPage = { viewModel.goToPage(state.currentPageIndex + 1) },
                                        onZoomIn = viewModel::zoomIn,
                                        onZoomOut = viewModel::zoomOut,
                                        onDownloadPdf = launchSaveExportedPdf,
                                        onSharePdf = launchShareExportedPdf,
                                        onLoadSamplePdf = { viewModel.loadSamplePdf() },
                                        onTranslateClick = { viewModel.translateDocument() }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (state.isScannerOpen) {
            ScannerModalDialog(
                pages = state.scannerPages,
                selectedIndex = state.selectedScanIndex,
                activeFilter = state.activeScanFilter,
                isCompiling = state.isCompilingScanPdf,
                onClose = { viewModel.closeScanner() },
                onCaptureBitmap = { bmp -> viewModel.addScannedBitmap(bmp) },
                onImportGalleryUris = { uris -> viewModel.importGalleryImages(uris) },
                onSelectPage = { idx -> viewModel.selectScanPage(idx) },
                onFilterSelected = { filter -> viewModel.setScanFilter(filter) },
                onRotateSelected = { delta -> viewModel.rotateSelectedScan(delta) },
                onMovePage = { idx, delta -> viewModel.moveScanPage(idx, delta) },
                onRemovePage = { idx -> viewModel.removeScanPage(idx) },
                onClearAll = { viewModel.clearScanPages() },
                onCompilePdf = { viewModel.compileScannedPagesToPdf() }
            )
        }
    }
}
