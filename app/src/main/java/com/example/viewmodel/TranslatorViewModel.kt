package com.example.viewmodel

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.GeminiPdfTranslatorRepository
import com.example.model.LoadedPdfDocument
import com.example.model.LogLevel
import com.example.model.PreviewMode
import com.example.model.ProcessLogEntry
import com.example.model.SOURCE_LANGUAGES
import com.example.model.ScanFilterType
import com.example.model.ScannedPageItem
import com.example.model.StudioDestination
import com.example.model.TARGET_LANGUAGES
import com.example.model.TranslationStatus
import com.example.pdf.PdfEngine
import com.example.scanner.ImageEnhancer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

private const val TAG = "TranslatorViewModel"
private const val MAX_FILE_BYTES = 225L * 1024L * 1024L

data class TranslatorUiState(
    val loadedDocument: LoadedPdfDocument? = null,
    val currentPageIndex: Int = 0,
    val originalPageBitmap: Bitmap? = null,
    val translatedPageBitmap: Bitmap? = null,
    val translatedPageCount: Int = 0,
    val preservedNouns: List<String> = emptyList(),
    val sourceLanguage: String = SOURCE_LANGUAGES.first().code,
    val targetLanguage: String = TARGET_LANGUAGES.first().code,
    val glossaryText: String = "",
    val preserveNouns: Boolean = true,
    val preserveLayout: Boolean = true,
    val preserveTypography: Boolean = true,
    val previewMode: PreviewMode = PreviewMode.SPLIT,
    val activeDestination: StudioDestination = StudioDestination.SETUP,
    val zoomScale: Float = 1.0f,
    val translationStatus: TranslationStatus = TranslationStatus.Idle,
    val logs: List<ProcessLogEntry> = emptyList(),
    val exportedPdfFile: File? = null,
    // Scanner state
    val isScannerOpen: Boolean = false,
    val scannerPages: List<ScannedPageItem> = emptyList(),
    val selectedScanIndex: Int = -1,
    val activeScanFilter: ScanFilterType = ScanFilterType.MAGIC,
    val isCompilingScanPdf: Boolean = false,
    // Transient snackbar message
    val userMessage: String? = null
)

class TranslatorViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = GeminiPdfTranslatorRepository()
    private val appContext = application.applicationContext

    private val _uiState = MutableStateFlow(TranslatorUiState())
    val uiState: StateFlow<TranslatorUiState> = _uiState.asStateFlow()

    private val originalBitmapCache = mutableMapOf<Int, Bitmap>()
    private val translatedBitmapCache = mutableMapOf<Int, Bitmap>()

    private var activeTranslationJob: Job? = null
    private var activeLoadJob: Job? = null

    fun consumeUserMessage() {
        _uiState.update { it.copy(userMessage = null) }
    }

    fun setDestination(destination: StudioDestination) {
        _uiState.update { it.copy(activeDestination = destination) }
    }

    fun setPreviewMode(mode: PreviewMode) {
        _uiState.update { it.copy(previewMode = mode) }
    }

    fun updateSourceLanguage(code: String) {
        _uiState.update { it.copy(sourceLanguage = code) }
    }

    fun updateTargetLanguage(code: String) {
        _uiState.update { it.copy(targetLanguage = code) }
    }

    fun updateGlossaryText(text: String) {
        _uiState.update { it.copy(glossaryText = text) }
    }

    fun setPreserveNouns(enabled: Boolean) {
        _uiState.update { it.copy(preserveNouns = enabled) }
    }

    fun setPreserveLayout(enabled: Boolean) {
        _uiState.update { it.copy(preserveLayout = enabled) }
    }

    fun setPreserveTypography(enabled: Boolean) {
        _uiState.update { it.copy(preserveTypography = enabled) }
    }

    fun zoomIn() {
        _uiState.update { it.copy(zoomScale = (it.zoomScale + 0.25f).coerceAtMost(2.5f)) }
    }

    fun zoomOut() {
        _uiState.update { it.copy(zoomScale = (it.zoomScale - 0.25f).coerceAtLeast(0.75f)) }
    }

    fun resetZoom() {
        _uiState.update { it.copy(zoomScale = 1.0f) }
    }

    fun loadPdfFromUri(uri: Uri) {
        activeLoadJob?.cancel()
        activeLoadJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    translationStatus = TranslationStatus.LoadingDocument,
                    userMessage = null
                )
            }
            try {
                val (fileName, fileSize) = queryFileMetadata(uri)
                if (fileSize > MAX_FILE_BYTES) {
                    _uiState.update {
                        it.copy(
                            translationStatus = TranslationStatus.Idle,
                            userMessage = "Ukuran file melebihi batas maksimal 225 MB."
                        )
                    }
                    return@launch
                }

                val cachedFile = PdfEngine.copyPdfUriToCache(appContext, uri, fileName)
                loadLocalPdfFile(cachedFile, fileName)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to load PDF from Uri", e)
                _uiState.update {
                    it.copy(
                        translationStatus = TranslationStatus.Error(
                            e.localizedMessage ?: "Gagal membuka file PDF."
                        ),
                        userMessage = "Gagal membuka PDF: ${e.localizedMessage ?: "Format tidak valid"}"
                    )
                }
            }
        }
    }

    fun loadSamplePdf() {
        activeLoadJob?.cancel()
        activeLoadJob = viewModelScope.launch {
            _uiState.update { it.copy(translationStatus = TranslationStatus.LoadingDocument) }
            try {
                val sampleFile = PdfEngine.createSamplePdf(appContext)
                loadLocalPdfFile(sampleFile, sampleFile.name)
                _uiState.update {
                    it.copy(userMessage = "Contoh PDF berhasil dimuat. Tekan Terjemahkan Dokumen Sekarang.")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to generate sample PDF", e)
                _uiState.update {
                    it.copy(
                        translationStatus = TranslationStatus.Error("Gagal membuat contoh PDF.")
                    )
                }
            }
        }
    }

    private suspend fun loadLocalPdfFile(file: File, displayName: String) {
        clearPageCaches()
        val pageCount = PdfEngine.getPageCount(file)
        if (pageCount <= 0) {
            throw IllegalStateException("File PDF tidak memiliki halaman yang dapat dibaca.")
        }

        val firstPage = PdfEngine.renderPageBitmap(file, 0)
        originalBitmapCache[0] = firstPage

        val doc = LoadedPdfDocument(
            fileName = displayName,
            fileSizeBytes = file.length(),
            pageCount = pageCount,
            file = file
        )

        _uiState.update {
            it.copy(
                loadedDocument = doc,
                currentPageIndex = 0,
                originalPageBitmap = firstPage,
                translatedPageBitmap = null,
                translatedPageCount = 0,
                preservedNouns = emptyList(),
                exportedPdfFile = null,
                logs = listOf(
                    ProcessLogEntry(
                        id = UUID.randomUUID().toString(),
                        message = "Dokumen dimuat: $displayName ($pageCount halaman).",
                        level = LogLevel.INFO
                    )
                ),
                translationStatus = TranslationStatus.Idle
            )
        }
    }

    fun removeDocument() {
        activeTranslationJob?.cancel()
        activeLoadJob?.cancel()
        clearPageCaches()
        _uiState.update {
            it.copy(
                loadedDocument = null,
                currentPageIndex = 0,
                originalPageBitmap = null,
                translatedPageBitmap = null,
                translatedPageCount = 0,
                preservedNouns = emptyList(),
                exportedPdfFile = null,
                logs = emptyList(),
                translationStatus = TranslationStatus.Idle,
                activeDestination = StudioDestination.SETUP
            )
        }
    }

    fun goToPage(index: Int) {
        val doc = _uiState.value.loadedDocument ?: return
        val safeIdx = index.coerceIn(0, doc.pageCount - 1)
        if (safeIdx == _uiState.value.currentPageIndex && _uiState.value.originalPageBitmap != null) return

        viewModelScope.launch {
            val origBmp = originalBitmapCache[safeIdx] ?: PdfEngine.renderPageBitmap(doc.file, safeIdx).also {
                originalBitmapCache[safeIdx] = it
            }
            val transBmp = translatedBitmapCache[safeIdx]
            _uiState.update {
                it.copy(
                    currentPageIndex = safeIdx,
                    originalPageBitmap = origBmp,
                    translatedPageBitmap = transBmp
                )
            }
        }
    }

    fun translateDocument() {
        val snapshot = _uiState.value
        val doc = snapshot.loadedDocument ?: return
        if (snapshot.translationStatus is TranslationStatus.Translating) return

        activeTranslationJob?.cancel()
        activeTranslationJob = viewModelScope.launch {
            translatedBitmapCache.clear()
            val accumulatedNouns = linkedSetOf<String>()

            _uiState.update {
                it.copy(
                    translatedPageBitmap = null,
                    translatedPageCount = 0,
                    preservedNouns = emptyList(),
                    exportedPdfFile = null,
                    activeDestination = StudioDestination.PREVIEW,
                    logs = listOf(
                        ProcessLogEntry(
                            id = UUID.randomUUID().toString(),
                            message = "Memulai terjemahan presisi tata letak ke ${snapshot.targetLanguage}...",
                            level = LogLevel.ACCENT
                        )
                    ),
                    translationStatus = TranslationStatus.Translating(
                        currentPage = 1,
                        totalPages = doc.pageCount,
                        progressFraction = 0.05f,
                        statusMessage = "Menyiapkan halaman 1 dari ${doc.pageCount}..."
                    )
                )
            }

            try {
                for (pageIdx in 0 until doc.pageCount) {
                    val pageNum = pageIdx + 1
                    appendLog("Halaman $pageNum/${doc.pageCount}: Merender kanvas & menganalisis layout...", LogLevel.INFO)

                    _uiState.update {
                        it.copy(
                            translationStatus = TranslationStatus.Translating(
                                currentPage = pageNum,
                                totalPages = doc.pageCount,
                                progressFraction = (pageIdx.toFloat() / doc.pageCount.toFloat()).coerceAtLeast(0.08f),
                                statusMessage = "Menganalisis & menerjemahkan halaman $pageNum..."
                            )
                        )
                    }

                    val origBitmap = originalBitmapCache[pageIdx]
                        ?: PdfEngine.renderPageBitmap(doc.file, pageIdx).also { originalBitmapCache[pageIdx] = it }

                    val pageResult = repository.translatePage(
                        pageIndex = pageIdx,
                        pageBitmap = origBitmap,
                        sourceLang = snapshot.sourceLanguage,
                        targetLang = snapshot.targetLanguage,
                        customGlossary = snapshot.glossaryText,
                        preserveNouns = snapshot.preserveNouns,
                        preserveLayout = snapshot.preserveLayout,
                        preserveTypography = snapshot.preserveTypography
                    )

                    pageResult.preservedNouns.forEach { accumulatedNouns.add(it) }
                    appendLog(
                        "Halaman $pageNum: ${pageResult.blocks.size} blok teks diterjemahkan; ${pageResult.preservedNouns.size} kata benda dipertahankan.",
                        LogLevel.ACCENT
                    )

                    val reconstructed = PdfEngine.reconstructTranslatedPage(
                        originalBitmap = origBitmap,
                        blocks = pageResult.blocks,
                        preserveLayout = snapshot.preserveLayout,
                        preserveTypography = snapshot.preserveTypography
                    )
                    translatedBitmapCache[pageIdx] = reconstructed

                    _uiState.update { state ->
                        state.copy(
                            translatedPageCount = translatedBitmapCache.size,
                            preservedNouns = accumulatedNouns.toList(),
                            originalPageBitmap = if (state.currentPageIndex == pageIdx) origBitmap else state.originalPageBitmap,
                            translatedPageBitmap = if (state.currentPageIndex == pageIdx) reconstructed else state.translatedPageBitmap,
                            translationStatus = TranslationStatus.Translating(
                                currentPage = pageNum,
                                totalPages = doc.pageCount,
                                progressFraction = pageNum.toFloat() / doc.pageCount.toFloat(),
                                statusMessage = "Halaman $pageNum selesai direkonstruksi"
                            )
                        )
                    }
                }

                appendLog("Menyusun dokumen akhir ke format PDF...", LogLevel.INFO)
                val exportedFile = PdfEngine.exportTranslatedPdf(
                    context = appContext,
                    originalPdfFile = doc.file,
                    pageCount = doc.pageCount,
                    translatedPages = translatedBitmapCache,
                    baseFileName = doc.fileName,
                    targetLanguageCode = snapshot.targetLanguage
                )

                appendLog("Selesai! Dokumen PDF hasil terjemahan siap diunduh.", LogLevel.SUCCESS)

                _uiState.update { state ->
                    state.copy(
                        exportedPdfFile = exportedFile,
                        translatedPageBitmap = translatedBitmapCache[state.currentPageIndex],
                        translationStatus = TranslationStatus.Completed(exportedFile),
                        userMessage = "Terjemahan selesai (${doc.pageCount} halaman)."
                    )
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Translation timed out", e)
                appendLog("Waktu tunggu Gemini AI habis. Silakan coba lagi.", LogLevel.ERROR)
                _uiState.update {
                    it.copy(
                        translationStatus = TranslationStatus.Error(
                            "Waktu proses habis. Periksa koneksi internet dan coba lagi."
                        )
                    )
                }
            } catch (e: CancellationException) {
                appendLog("Proses terjemahan dibatalkan oleh pengguna.", LogLevel.ERROR)
                _uiState.update {
                    it.copy(
                        translationStatus = TranslationStatus.Idle,
                        userMessage = "Proses terjemahan dibatalkan."
                    )
                }
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Translation failed", e)
                val errMsg = e.localizedMessage ?: "Gagal menerjemahkan dokumen dengan Gemini AI."
                appendLog("Error: $errMsg", LogLevel.ERROR)
                _uiState.update {
                    it.copy(translationStatus = TranslationStatus.Error(errMsg))
                }
            }
        }
    }

    fun cancelTranslation() {
        activeTranslationJob?.cancel()
    }

    fun copyExportedPdfToUri(destinationUri: Uri) {
        val exported = _uiState.value.exportedPdfFile ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                appContext.contentResolver.openOutputStream(destinationUri)?.use { out ->
                    exported.inputStream().use { input -> input.copyTo(out) }
                }
                _uiState.update {
                    it.copy(userMessage = "PDF hasil terjemahan berhasil disimpan.")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to save PDF to user URI", e)
                _uiState.update {
                    it.copy(userMessage = "Gagal menyimpan PDF: ${e.localizedMessage}")
                }
            }
        }
    }

    // ==========================================
    // Built-in Scanner Actions
    // ==========================================

    fun openScanner() {
        if (_uiState.value.translationStatus is TranslationStatus.Translating) {
            _uiState.update { it.copy(userMessage = "Tunggu proses terjemahan selesai atau batalkan terlebih dahulu.") }
            return
        }
        _uiState.update { it.copy(isScannerOpen = true) }
    }

    fun closeScanner() {
        _uiState.update { it.copy(isScannerOpen = false) }
    }

    fun addScannedBitmap(rawBitmap: Bitmap) {
        viewModelScope.launch(Dispatchers.Default) {
            val filter = _uiState.value.activeScanFilter
            val processed = ImageEnhancer.applyScanFilter(rawBitmap, 0, filter)
            val newItem = ScannedPageItem(
                id = UUID.randomUUID().toString(),
                rawBitmap = rawBitmap,
                processedBitmap = processed,
                rotationDegrees = 0,
                filter = filter
            )
            _uiState.update { state ->
                val updated = state.scannerPages + newItem
                state.copy(
                    scannerPages = updated,
                    selectedScanIndex = updated.lastIndex,
                    userMessage = "Halaman ke-${updated.size} ditambahkan ke antrean scan."
                )
            }
        }
    }

    fun importGalleryImages(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val filter = _uiState.value.activeScanFilter
            val added = mutableListOf<ScannedPageItem>()
            withContext(Dispatchers.IO) {
                for (uri in uris) {
                    try {
                        appContext.contentResolver.openInputStream(uri)?.use { stream ->
                            val raw = BitmapFactory.decodeStream(stream) ?: return@use
                            val processed = ImageEnhancer.applyScanFilter(raw, 0, filter)
                            added += ScannedPageItem(
                                id = UUID.randomUUID().toString(),
                                rawBitmap = raw,
                                processedBitmap = processed,
                                rotationDegrees = 0,
                                filter = filter
                            )
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed to decode gallery image $uri", e)
                    }
                }
            }

            if (added.isNotEmpty()) {
                _uiState.update { state ->
                    val updated = state.scannerPages + added
                    state.copy(
                        scannerPages = updated,
                        selectedScanIndex = updated.lastIndex,
                        userMessage = "${added.size} foto dokumen ditambahkan."
                    )
                }
            }
        }
    }

    fun selectScanPage(index: Int) {
        _uiState.update { state ->
            if (index in state.scannerPages.indices) {
                state.copy(
                    selectedScanIndex = index,
                    activeScanFilter = state.scannerPages[index].filter
                )
            } else {
                state
            }
        }
    }

    fun setScanFilter(filter: ScanFilterType) {
        val state = _uiState.value
        val idx = state.selectedScanIndex
        _uiState.update { it.copy(activeScanFilter = filter) }
        if (idx !in state.scannerPages.indices) return

        viewModelScope.launch(Dispatchers.Default) {
            val item = state.scannerPages[idx]
            val processed = ImageEnhancer.applyScanFilter(item.rawBitmap, item.rotationDegrees, filter)
            _uiState.update { current ->
                val list = current.scannerPages.toMutableList()
                if (idx in list.indices) {
                    list[idx] = list[idx].copy(processedBitmap = processed, filter = filter)
                }
                current.copy(scannerPages = list)
            }
        }
    }

    fun rotateSelectedScan(deltaDegrees: Int) {
        val state = _uiState.value
        val idx = state.selectedScanIndex
        if (idx !in state.scannerPages.indices) return

        viewModelScope.launch(Dispatchers.Default) {
            val item = state.scannerPages[idx]
            val newRot = ((item.rotationDegrees + deltaDegrees) % 360 + 360) % 360
            val processed = ImageEnhancer.applyScanFilter(item.rawBitmap, newRot, item.filter)
            _uiState.update { current ->
                val list = current.scannerPages.toMutableList()
                if (idx in list.indices) {
                    list[idx] = list[idx].copy(rotationDegrees = newRot, processedBitmap = processed)
                }
                current.copy(scannerPages = list)
            }
        }
    }

    fun moveScanPage(index: Int, delta: Int) {
        _uiState.update { state ->
            val target = index + delta
            if (index !in state.scannerPages.indices || target !in state.scannerPages.indices) return@update state
            val list = state.scannerPages.toMutableList()
            val item = list.removeAt(index)
            list.add(target, item)
            state.copy(scannerPages = list, selectedScanIndex = target)
        }
    }

    fun removeScanPage(index: Int) {
        _uiState.update { state ->
            if (index !in state.scannerPages.indices) return@update state
            val list = state.scannerPages.toMutableList()
            list.removeAt(index)
            val newSelected = when {
                list.isEmpty() -> -1
                state.selectedScanIndex >= list.size -> list.lastIndex
                else -> state.selectedScanIndex
            }
            state.copy(scannerPages = list, selectedScanIndex = newSelected)
        }
    }

    fun clearScanPages() {
        _uiState.update { it.copy(scannerPages = emptyList(), selectedScanIndex = -1) }
    }

    fun compileScannedPagesToPdf() {
        val pages = _uiState.value.scannerPages
        if (pages.isEmpty()) return

        viewModelScope.launch {
            _uiState.update { it.copy(isCompilingScanPdf = true) }
            try {
                val bitmaps = pages.map { it.processedBitmap }
                val compiledFile = PdfEngine.compileScannedImagesToPdf(appContext, bitmaps)
                loadLocalPdfFile(compiledFile, compiledFile.name)
                _uiState.update {
                    it.copy(
                        isCompilingScanPdf = false,
                        isScannerOpen = false,
                        userMessage = "PDF hasil scan (${pages.size} hal) siap diterjemahkan."
                    )
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to compile scanned PDF", e)
                _uiState.update {
                    it.copy(
                        isCompilingScanPdf = false,
                        userMessage = "Gagal menyusun PDF hasil scan."
                    )
                }
            }
        }
    }

    private fun appendLog(message: String, level: LogLevel) {
        _uiState.update { state ->
            state.copy(
                logs = state.logs + ProcessLogEntry(
                    id = UUID.randomUUID().toString(),
                    message = message,
                    level = level
                )
            )
        }
    }

    private fun clearPageCaches() {
        originalBitmapCache.clear()
        translatedBitmapCache.clear()
    }

    private suspend fun queryFileMetadata(uri: Uri): Pair<String, Long> = withContext(Dispatchers.IO) {
        var name = "dokumen.pdf"
        var size = 0L
        appContext.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx != -1) {
                    name = cursor.getString(nameIdx) ?: name
                }
                if (sizeIdx != -1) {
                    size = cursor.getLong(sizeIdx)
                }
            }
        }
        name to size
    }

    override fun onCleared() {
        super.onCleared()
        clearPageCaches()
    }
}
