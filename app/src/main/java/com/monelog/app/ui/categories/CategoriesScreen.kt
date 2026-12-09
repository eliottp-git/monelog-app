package com.monelog.app.ui.categories

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.monelog.app.Services
import com.monelog.app.data.CategoryEntity
import com.monelog.app.ui.CategoryIcons
import com.monelog.app.ui.theme.*
import kotlinx.coroutines.launch
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoriesScreen(services: Services, onBack: () -> Unit, onEdit: (id: String?, isIncome: Boolean) -> Unit) {
    val all by services.repo.categories.collectAsStateWithLifecycle(emptyList())
    var income by rememberSaveable { mutableStateOf(false) }
    val list = all.filter { it.isIncome == income && it.parentCategoryId == null }.sortedBy { it.position }
    val scope = rememberCoroutineScope()

    fun move(i: Int, delta: Int) {
        val j = i + delta
        if (j !in list.indices) return
        val reordered = list.toMutableList().apply { add(j, removeAt(i)) }
        scope.launch { services.repo.saveCategories(reordered.mapIndexedNotNull { idx, c -> if (c.position != idx) c.copy(position = idx) else null }) }
    }

    Scaffold(
        containerColor = Bg,
        topBar = {
            TopAppBar(
                title = { Text("Categories", fontWeight = FontWeight.Bold) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Bg),
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { onEdit(null, income) }, containerColor = Accent, shape = RoundedCornerShape(22.dp)) {
                Icon(Icons.Filled.Add, "Add category", tint = Color.White)
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad)) {
            Row(Modifier.align(Alignment.CenterHorizontally).padding(8.dp).clip(RoundedCornerShape(50)).background(Surface1)) {
                listOf(false to "EXPENSES", true to "INCOME").forEach { (inc, label) ->
                    val sel = income == inc
                    Box(
                        Modifier.clip(RoundedCornerShape(50)).background(if (sel) (if (inc) IncomeGreen else ExpenseRed) else Color.Transparent)
                            .clickable { income = inc }.padding(horizontal = 36.dp, vertical = 14.dp)
                    ) { Text(label, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp) }
                }
            }
            LazyColumn(contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 100.dp)) {
                itemsIndexed(list, key = { _, c -> c.id }) { i, c ->
                    Surface(
                        onClick = { onEdit(c.id, c.isIncome) }, shape = RoundedCornerShape(20.dp), color = Surface1,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    ) {
                        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(CategoryIcons.get(c.icon), null, tint = Color(c.color), modifier = Modifier.size(28.dp))
                            Spacer(Modifier.width(16.dp))
                            Text(c.name, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            IconButton(onClick = { move(i, -1) }, enabled = i > 0) { Icon(Icons.Filled.KeyboardArrowUp, "Move up") }
                            IconButton(onClick = { move(i, 1) }, enabled = i < list.lastIndex) { Icon(Icons.Filled.KeyboardArrowDown, "Move down") }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditCategoryScreen(services: Services, id: String?, startIncome: Boolean, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var existing by remember { mutableStateOf<CategoryEntity?>(null) }
    var name by remember { mutableStateOf("") }
    var icon by remember { mutableStateOf("other") }
    var color by remember { mutableIntStateOf(CategoryIcons.colors[5]) }
    var isIncome by remember { mutableStateOf(startIncome) }
    var usage by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    LaunchedEffect(id) {
        if (id != null) services.db.categories().get(id)?.let {
            existing = it; name = it.name; icon = it.icon; color = it.color; isIncome = it.isIncome
            usage = services.repo.countForCategory(it.id)
        }
    }

    Scaffold(
        containerColor = Bg,
        topBar = {
            TopAppBar(
                title = { Text(if (id == null) "New category" else "Edit category", fontWeight = FontWeight.Bold) },
                navigationIcon = { IconButton(onClick = onDone) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Bg),
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)).background(Color(color).copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                    Icon(CategoryIcons.get(icon), null, tint = Color(color), modifier = Modifier.size(32.dp))
                }
                Spacer(Modifier.width(12.dp))
                OutlinedTextField(name, { name = it; error = null }, label = { Text("Name") }, singleLine = true,
                    shape = RoundedCornerShape(18.dp), modifier = Modifier.weight(1f))
            }
            if (id == null) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(!isIncome, { isIncome = false }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Expense") }
                    SegmentedButton(isIncome, { isIncome = true }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("Income") }
                }
            }
            Text("Colour", color = Muted)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                CategoryIcons.colors.forEach { c ->
                    Box(
                        Modifier.weight(1f).aspectRatio(1f).clip(CircleShape).background(Color(c))
                            .then(if (c == color) Modifier.border(3.dp, Color.White, CircleShape) else Modifier)
                            .clickable { color = c }
                    )
                }
            }
            Text("Icon", color = Muted)
            LazyVerticalGrid(GridCells.Adaptive(52.dp), modifier = Modifier.weight(1f)) {
                items(CategoryIcons.all.keys.toList()) { k ->
                    Box(
                        Modifier.padding(4.dp).aspectRatio(1f).clip(RoundedCornerShape(14.dp))
                            .background(if (k == icon) Color(color).copy(alpha = 0.25f) else Surface1)
                            .clickable { icon = k },
                        contentAlignment = Alignment.Center,
                    ) { Icon(CategoryIcons.get(k), k, tint = if (k == icon) Color(color) else Color(0xFFCFCFDB)) }
                }
            }
            error?.let { Text(it, color = ExpenseRed) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (existing != null) {
                    OutlinedButton(onClick = {
                        if (usage > 0) error = "Used by $usage records, so it can't be deleted. Rename it instead."
                        else confirmDelete = true
                    }, shape = RoundedCornerShape(18.dp), modifier = Modifier.height(52.dp)) { Text("Delete", color = ExpenseRed) }
                }
                Button(
                    onClick = {
                        if (name.isBlank()) { error = "Enter a name"; return@Button }
                        scope.launch {
                            val c = existing?.copy(name = name.trim(), icon = icon, color = color)
                                ?: CategoryEntity(UUID.randomUUID().toString(), null, name.trim(), icon, color, isIncome, services.repo.nextCategoryPosition(isIncome))
                            services.repo.saveCategory(c)
                            onDone()
                        }
                    },
                    shape = RoundedCornerShape(18.dp), modifier = Modifier.weight(1f).height(52.dp),
                ) { Text("Save", fontWeight = FontWeight.Bold) }
            }
            Spacer(Modifier.navigationBarsPadding().height(8.dp))
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete \"$name\"?") },
            confirmButton = { TextButton(onClick = { scope.launch { existing?.let { services.repo.saveCategory(it.copy(deleted = true)) }; onDone() } }) { Text("Delete", color = ExpenseRed) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}
