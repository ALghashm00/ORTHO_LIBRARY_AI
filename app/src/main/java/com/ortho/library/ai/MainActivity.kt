package com.ortho.library.ai

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.ui.text.input.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.input.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.LayoutDirection
import com.ortho.library.ai.data.BookEntity
import com.ortho.library.ai.data.BookStatus
import com.ortho.library.ai.data.FilterKind
import com.ortho.library.ai.data.ImportPhase
import com.ortho.library.ai.data.ImportProgress
import com.ortho.library.ai.data.IndexPhase
import com.ortho.library.ai.data.IndexProgress
import com.ortho.library.ai.data.LibraryFilter
import com.ortho.library.ai.data.PdfPageSource
import com.ortho.library.ai.evidence.AnswerResult
import com.ortho.library.ai.evidence.EvidenceStatus
import com.ortho.library.ai.model.ModelEntity
import com.ortho.library.ai.model.ModelImportProgress
import com.ortho.library.ai.model.ModelPhase
import java.io.File
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                OrthoScreen(viewModel)
            }
        }
    }
}

private data class ViewerTarget(val bookId: Long, val page: Int)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OrthoScreen(vm: MainViewModel) {
    // Force RTL for Arabic UI
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        val books by vm.books.collectAsState()
        val imports by vm.imports.collectAsState()
        val indexing by vm.indexing.collectAsState()
        val models by vm.models.collectAsState()
        val modelImports by vm.modelImports.collectAsState()
        val visibleBooks by vm.visibleBooks.collectAsState()
        val specialties by vm.specialties.collectAsState()
        val collections by vm.collections.collectAsState()
        val tags by vm.tags.collectAsState()
        val filter by vm.filter.collectAsState()
        val showUnsupported by vm.showUnsupported.collectAsState()

        var tab by remember { mutableIntStateOf(0) }
        var viewer by remember { mutableStateOf<ViewerTarget?>(null) }

        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty()) vm.import(uris)
        }
        val modelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty()) vm.importModel(uris)
        }

        val openCitation: (Long, Int) -> Unit = { bookId, page -> viewer = ViewerTarget(bookId, page) }

        if (viewer != null) {
            val target = viewer!!
            val book = books.firstOrNull { it.id == target.bookId }
            if (book != null) {
                PdfViewerScreen(book, target.page, onClose = { viewer = null })
            } else {
                Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                    Text("الكتاب غير موجود في المكتبة")
                    TextButton(onClick = { viewer = null }) { Text("عودة") }
                }
            }
            return
        }

    Scaffold(
        topBar = { TopAppBar(title = { Text("ORTHO LIBRARY AI — Phase 5") }) },
        floatingActionButton = {
            if (tab == 0) {
                FloatingActionButton(onClick = { picker.launch(arrayOf("application/pdf")) }) { Text("+") }
            }
        },
    ) { padding ->
        Column(modifier = Modifier.padding(padding).fillMaxSize()) {
            PrimaryTabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("المكتبة") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("السؤال") })
                Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text("الإعدادات") })
            }

            when (tab) {
                0 -> LibraryTab(
                    vm = vm,
                    books = visibleBooks,
                    total = books.size,
                    imports = imports,
                    indexing = indexing,
                    specialties = specialties,
                    collections = collections,
                    tags = tags,
                    filter = filter,
                )

                1 -> AskTab(vm, books, models, showUnsupported, openCitation)

                2 -> SettingsTab(
                    vm = vm,
                    models = models,
                    modelImports = modelImports,
                    showUnsupported = showUnsupported,
                    onImportModel = { modelPicker.launch(arrayOf("*/*")) },
                )
            }
        }
    }
}

@Composable
private fun LibraryTab(
    vm: MainViewModel,
    books: List<BookEntity>,
    total: Int,
    imports: List<ImportProgress>,
    indexing: List<IndexProgress>,
    specialties: List<String>,
    collections: List<String>,
    tags: List<String>,
    filter: LibraryFilter,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            text = "الكتب المعروضة: ${books.size} / $total — الحد الأقصى ١٠",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
            FilterChip(
                selected = filter.kind == FilterKind.ALL,
                onClick = { vm.setFilter(FilterKind.ALL) },
                label = { Text("الكل") },
            )
            FilterChip(
                selected = filter.kind == FilterKind.RECENT,
                onClick = { vm.setFilter(FilterKind.RECENT) },
                label = { Text("حديث") },
            )
            specialties.forEach { value ->
                FilterChip(
                    selected = filter.kind == FilterKind.SPECIALTY && filter.value == value,
                    onClick = { vm.setFilter(FilterKind.SPECIALTY, value) },
                    label = { Text("تخصص: $value") },
                )
            }
            collections.forEach { value ->
                FilterChip(
                    selected = filter.kind == FilterKind.COLLECTION && filter.value == value,
                    onClick = { vm.setFilter(FilterKind.COLLECTION, value) },
                    label = { Text("مجموعة: $value") },
                )
            }
            tags.forEach { value ->
                FilterChip(
                    selected = filter.kind == FilterKind.TAG && filter.value == value,
                    onClick = { vm.setFilter(FilterKind.TAG, value) },
                    label = { Text("وسم: $value") },
                )
            }
        }

        LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f)) {
            items(imports, key = { it.jobId }) { item -> ImportRow(item, vm) }
        }

        LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f)) {
            items(indexing, key = { it.bookId }) { item -> IndexRow(item, vm) }
        }

        HorizontalDivider()

        LazyColumn(modifier = Modifier.weight(2f).fillMaxWidth()) {
            items(books, key = { it.id }) { book -> BookRow(book, vm) }
        }
    }
}

@Composable
private fun AskTab(
    vm: MainViewModel,
    books: List<BookEntity>,
    models: List<ModelEntity>,
    showUnsupported: Boolean,
    onOpenCitation: (Long, Int) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var answer by remember { mutableStateOf<AnswerResult?>(null) }
    var searched by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var scopeSelection by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var scopeTouched by remember { mutableStateOf(false) }
    val indexed = books.filter { it.indexed && it.status == BookStatus.READY }
    val scope = rememberCoroutineScope()

    LaunchedEffect(indexed.map { it.id }) {
        if (!scopeTouched) scopeSelection = indexed.map { it.id }.toSet()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
    ) {
        Text(
            text = "المصدر: ${models.firstOrNull { it.isSelected }?.name ?: "أدلة فقط — بلا نموذج"}",
            style = MaterialTheme.typography.bodyMedium,
        )
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("اسأل من مكتبتك فقط") },
            modifier = Modifier.fillMaxWidth(),
        )

        Text("الكتب داخل نطاق البحث:", style = MaterialTheme.typography.titleSmall)
        indexed.forEach { book ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        scopeTouched = true
                        scopeSelection = if (book.id in scopeSelection) {
                            scopeSelection - book.id
                        } else {
                            scopeSelection + book.id
                        }
                    },
            ) {
                Checkbox(
                    checked = book.id in scopeSelection,
                    onCheckedChange = null,
                )
                Text(book.title, modifier = Modifier.padding(top = 12.dp))
            }
        }

        Button(
            onClick = {
                busy = true
                scope.launch {
                    answer = vm.answer(query, scopeSelection.toList())
                    searched = true
                    busy = false
                }
            },
            enabled = !busy && query.isNotBlank(),
        ) {
            Text(if (busy) "جارٍ البحث..." else "اسأل")
        }

        if (searched && answer != null) {
            AnswerPanel(answer!!, showUnsupported = showUnsupported, onOpenCitation)
        }
    }
}

@Composable
private fun SettingsTab(
    vm: MainViewModel,
    models: List<ModelEntity>,
    modelImports: List<ModelImportProgress>,
    showUnsupported: Boolean,
    onImportModel: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val nCtx by vm.modelNContext.collectAsState()
    val temperature by vm.modelTemperature.collectAsState()
    val topP by vm.modelTopP.collectAsState()
    val topK by vm.modelTopK.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
    ) {
        Text("النموذج المحلي", style = MaterialTheme.typography.titleMedium)
        Text("الحالي: ${models.firstOrNull { it.isSelected }?.name ?: "أدلة فقط"}")
        Button(onClick = onImportModel) { Text("استيراد GGUF") }

        modelImports.forEach { item -> ModelImportRow(item, vm) }

        models.forEach { model ->
            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Text(
                    text = "${if (model.isSelected) "● " else ""}${model.name} — ${model.sizeBytes / 1_048_576} MB",
                    modifier = Modifier.weight(1f),
                )
                if (!model.isSelected) {
                    TextButton(onClick = { scope.launch { vm.selectModel(model.id) } }) { Text("اختيار") }
                }
                TextButton(onClick = { scope.launch { vm.deleteModel(model.id) } }) { Text("حذف") }
            }
            Text(model.sha256.take(16), style = MaterialTheme.typography.bodySmall)
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

        // Model Settings Section
        Text("إعدادات النموذج", style = MaterialTheme.typography.titleMedium)
        Text("هذه الإعدادات تؤثر على جودة وسرعة التوليد", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 12.dp))

        // n_ctx setting
        SettingRow(
            label = "حجم السياق (n_ctx)",
            description = "حجم نافذة السياق. أكبر = سياق أطول لكن يستهلك ذاكرة أكثر",
            currentValue = nCtx.toString(),
            onValueChange = { newValue ->
                scope.launch { vm.setModelNContext(newValue.toInt()) }
            },
            inputType = SettingInputType.Number,
            minValue = 512,
            maxValue = 8192,
        )

        // temperature setting
        SettingRow(
            label = "درجة الحرارة (Temperature)",
            description = "يتحكم في العشوائية. 0.0 = حتمي، 1.0 = إبداعي جداً",
            currentValue = "%.2f".format(temperature),
            onValueChange = { newValue ->
                scope.launch { vm.setModelTemperature(newValue.toFloat()) }
            },
            inputType = SettingInputType.Slider,
            minValue = 0.0f,
            maxValue = 1.0f,
            step = 0.05f,
        )

        // top_p setting
        SettingRow(
            label = "Top-p (Nucleus Sampling)",
            description = "عتبة الاحتمال التراكمي. أقل = أكثر تركيزاً",
            currentValue = "%.2f".format(topP),
            onValueChange = { newValue ->
                scope.launch { vm.setModelTopP(newValue.toFloat()) }
            },
            inputType = SettingInputType.Slider,
            minValue = 0.1f,
            maxValue = 1.0f,
            step = 0.05f,
        )

        // top_k setting
        SettingRow(
            label = "Top-k",
            description = "عدد الرموز المرشحة في كل خطوة. 0 = معطل",
            currentValue = topK.toString(),
            onValueChange = { newValue ->
                scope.launch { vm.setModelTopK(newValue.toInt()) }
            },
            inputType = SettingInputType.Number,
            minValue = 0,
            maxValue = 100,
        )

        HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { vm.toggleUnsupported() },
        ) {
            Checkbox(checked = showUnsupported, onCheckedChange = { vm.toggleUnsupported() })
            Text("إظهار الجمل غير المدعومة للمراجعة فقط", modifier = Modifier.padding(top = 12.dp))
        }
        Text(
            "بدون نموذج تُعرض الأدلة حرفياً من مكتبتك. النموذج لا يرى أسماء الكتب ولا أرقام الصفحات.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

enum class SettingInputType { Number, Slider }

@Composable
private fun SettingRow(
    label: String,
    description: String,
    currentValue: String,
    onValueChange: (Number) -> Unit,
    inputType: SettingInputType,
    minValue: Number = 0,
    maxValue: Number = 100,
    step: Float = 1f,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(label, style = MaterialTheme.typography.titleSmall)
        Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

        when (inputType) {
            SettingInputType.Number -> {
                OutlinedTextField(
                    value = currentValue,
                    onValueChange = { text ->
                        text.toIntOrNull()?.let { onValueChange(it) }
                    },
                    label = { Text("القيمة الحالية: $currentValue") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            }
            SettingInputType.Slider -> {
                val sliderPosition = remember { mutableStateOf(
                    ((currentValue.toFloat() - minValue.toFloat()) / (maxValue.toFloat() - minValue.toFloat())).coerceIn(0f, 1f)
                ) }
                Slider(
                    modifier = Modifier.fillMaxWidth(),
                    value = sliderPosition.value,
                    onValueChange = { newPos ->
                        sliderPosition.value = newPos
                        val newValue = minValue.toFloat() + newPos * (maxValue.toFloat() - minValue.toFloat())
                        val stepped = (newValue / step).roundToInt() * step
                        onValueChange(stepped)
                    },
                    valueRange = 0f..1f,
                    steps = ((maxValue.toFloat() - minValue.toFloat()) / step).toInt(),
                )
                Text("القيمة الحالية: $currentValue", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun ModelImportRow(item: ModelImportProgress, vm: MainViewModel) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(modifier = Modifier.fillMaxWidth()) {
            Text("${item.phase} — ${item.displayName}", modifier = Modifier.weight(1f))
            if (item.phase in setOf(ModelPhase.HASHING, ModelPhase.MOVING)) {
                TextButton(onClick = { vm.cancelModelImport(item.jobId) }) { Text("إلغاء") }
            }
        }
        if (item.totalBytes > 0) {
            LinearProgressIndicator(
                progress = { (item.copiedBytes.toFloat() / item.totalBytes.toFloat()).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item.error?.let { Text("الخطأ: $it", color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
private fun AnswerPanel(
    result: AnswerResult,
    showUnsupported: Boolean,
    onOpenCitation: (Long, Int) -> Unit,
) {
    val status = when (result.status) {
        EvidenceStatus.GROUNDED -> "إجابة من النص"
        EvidenceStatus.INSUFFICIENT -> "الأدلة غير كافية"
        EvidenceStatus.CONFLICT -> "تنبيه تعارض"
    }
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(status, style = MaterialTheme.typography.titleMedium)
        Text(result.visibleText, style = MaterialTheme.typography.bodyMedium)

        result.conflicts.forEach { conflict ->
            Text(
                "تعارض: ${conflict.key} — " + conflict.readings.joinToString(" مقابل ") { it.value },
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }

        if (showUnsupported && result.unsupported.isNotEmpty()) {
            Text("جمل غير مدعومة (ليست جزءاً من الإجابة):", style = MaterialTheme.typography.labelLarge)
            result.unsupported.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
        }

        if (result.items.isNotEmpty()) {
            Text("رقاقات الاقتباس — اضغط لفتح الصفحة:", style = MaterialTheme.typography.labelLarge)
            (result.citations.ifEmpty { result.items }).forEach { item ->
                Card(
                    onClick = { onOpenCitation(item.bookId, item.pageNo) },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            "[${item.label}] ${item.bookTitle} — صفحة ${item.pageNo}",
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Text(item.quote, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun ImportRow(item: ImportProgress, vm: MainViewModel) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "${item.phase} — ${item.displayName}",
                modifier = Modifier.weight(1f),
            )
            if (item.phase in setOf(
                    ImportPhase.RESERVING,
                    ImportPhase.HASHING,
                    ImportPhase.VALIDATING,
                    ImportPhase.MOVING,
                )
            ) {
                TextButton(onClick = { vm.cancelImport(item.jobId) }) { Text("إلغاء") }
            }
        }

        item.error?.let { Text("الخطأ: $it", color = MaterialTheme.colorScheme.error) }

        when (item.phase) {
            ImportPhase.HASHING -> {
                if (item.totalBytes > 0) {
                    LinearProgressIndicator(
                        progress = { (item.copiedBytes.toFloat() / item.totalBytes.toFloat()).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                Text("${item.copiedBytes} بايت")
            }

            ImportPhase.VALIDATING, ImportPhase.MOVING, ImportPhase.DONE -> {
                if (item.totalPages > 0) {
                    Text("الصفحات: ${item.totalPages}")
                }
            }

            else -> Unit
        }
    }
}

@Composable
private fun IndexRow(item: IndexProgress, vm: MainViewModel) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "${item.phase} — ${item.title} (${item.page}/${item.totalPages})",
                modifier = Modifier.weight(1f),
            )
            if (item.phase in setOf(IndexPhase.QUEUED, IndexPhase.EXTRACTING, IndexPhase.SAVING)) {
                TextButton(onClick = { vm.cancelIndex(item.bookId) }) { Text("إلغاء") }
            }
        }
        item.error?.let { Text("الخطأ: $it", color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
private fun BookRow(book: BookEntity, vm: MainViewModel) {
    var editing by remember { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(book.title, style = MaterialTheme.typography.titleMedium)
        Text(
            "${book.author.ifBlank { "بدون مؤلف" }} — ${book.pageCount} صفحة — ${book.status}" +
                if (!book.indexed) " — غير مفهرس" else "",
            style = MaterialTheme.typography.bodyMedium,
        )
        if (book.specialty.isNotBlank() || book.collection.isNotBlank()) {
            Text(
                listOf(book.specialty, book.collection).filter { it.isNotBlank() }.joinToString(" — "),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        TextButton(onClick = { editing = true }) { Text("تفاصيل") }
    }
    if (editing) {
        EditBookDialog(book, vm, onClose = { editing = false })
    }
}

@Composable
private fun EditBookDialog(book: BookEntity, vm: MainViewModel, onClose: () -> Unit) {
    var title by remember { mutableStateOf(book.title) }
    var author by remember { mutableStateOf(book.author) }
    var specialty by remember { mutableStateOf(book.specialty) }
    var collection by remember { mutableStateOf(book.collection) }
    var tagsText by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    LaunchedEffect(book.id) { tagsText = vm.tagsFor(book.id).joinToString(", ") }

    Dialog(onDismissRequest = onClose) {
        Surface(shape = RoundedCornerShape(12.dp), tonalElevation = 4.dp) {
            Column(
                modifier = Modifier
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text("تفاصيل الكتاب", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("العنوان") })
                OutlinedTextField(value = author, onValueChange = { author = it }, label = { Text("المؤلف") })
                OutlinedTextField(value = specialty, onValueChange = { specialty = it }, label = { Text("التخصص") })
                OutlinedTextField(value = collection, onValueChange = { collection = it }, label = { Text("المجموعة") })
                OutlinedTextField(value = tagsText, onValueChange = { tagsText = it }, label = { Text("الوسوم (بفاصلة)") })
                Row(modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = onClose, modifier = Modifier.weight(1f)) { Text("إلغاء") }
                    Button(
                        onClick = {
                            scope.launch {
                                vm.updateMetadata(book.id, title, author, specialty, collection)
                                vm.setTags(book.id, tagsText)
                                onClose()
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("حفظ") }
                }
            }
        }
    }
}

@Composable
private fun PdfViewerScreen(book: BookEntity, page: Int, onClose: () -> Unit) {
    var index by remember { mutableIntStateOf(PdfPageSource.initialIndex(page)) }
    var count by remember { mutableIntStateOf(book.pageCount) }
    var bitmap by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(book.path, index) {
        error = null
        try {
            PdfPageSource(File(book.path)).use { source ->
                count = source.pageCount
                if (index >= count) index = (count - 1).coerceAtLeast(0)
                bitmap = source.render(index).asImageBitmap()
            }
        } catch (e: Exception) {
            bitmap = null
            error = e.message ?: "تعذّر عرض صفحة PDF"
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
            TextButton(onClick = onClose, modifier = Modifier.weight(1f)) { Text("إغلاق") }
            Text("صفحة ${index + 1} من $count — ${book.title}")
        }
        error?.let { message ->
            Text(message, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
        } ?: bitmap?.let { image ->
            Image(
                bitmap = image,
                contentDescription = "صفحة ${index + 1}",
                modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
            )
        }
        Row(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
            Button(
                onClick = { index = (index - 1).coerceAtLeast(0) },
                enabled = index > 0,
                modifier = Modifier.weight(1f),
            ) { Text("السابق") }
            Button(
                onClick = { index = (index + 1).coerceAtMost(count - 1) },
                enabled = count > 1 && index < count - 1,
                modifier = Modifier.weight(1f),
            ) { Text("التالي") }
        }
    }
}
