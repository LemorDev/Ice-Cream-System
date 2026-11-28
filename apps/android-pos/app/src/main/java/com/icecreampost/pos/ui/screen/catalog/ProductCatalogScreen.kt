package com.icecreampost.pos.ui.screen.catalog

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import coil.compose.SubcomposeAsyncImage
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.icecreampost.pos.data.local.entity.ProductEntity
import com.icecreampost.pos.domain.model.CartLine
import com.icecreampost.pos.domain.model.ADD_ON_PRICE_CENTS
import com.icecreampost.pos.domain.model.MenuAvailability
import com.icecreampost.pos.domain.model.receiptName
import com.icecreampost.pos.ui.PosViewModel
import com.icecreampost.pos.ui.component.PosIcon
import com.icecreampost.pos.ui.component.PosSymbol
import com.icecreampost.pos.ui.component.QuantityStepper
import com.icecreampost.pos.ui.component.ScreenHeader
import com.icecreampost.pos.ui.component.ServingFilter
import com.icecreampost.pos.ui.component.formatMoney
import com.icecreampost.pos.ui.screen.checkout.toCentsOrNull
import java.util.Locale

@Composable
fun ProductCatalogScreen(
    viewModel: PosViewModel,
    onSaleComplete: () -> Unit,
    onOperatingDay: () -> Unit,
    focusMode: Boolean = false,
    onToggleFocusMode: () -> Unit = {},
) {
    val products by viewModel.filteredProducts.collectAsStateWithLifecycle()
    val catalog by viewModel.products.collectAsStateWithLifecycle()
    val categories by viewModel.categories.collectAsStateWithLifecycle()
    val query by viewModel.query.collectAsStateWithLifecycle()
    val selectedCategory by viewModel.category.collectAsStateWithLifecycle()
    val selectedServing by viewModel.serving.collectAsStateWithLifecycle()
    val cartLines by viewModel.cartLines.collectAsStateWithLifecycle()
    val addOnsEnabled by viewModel.addOnsEnabled.collectAsStateWithLifecycle()
    val multipleAddOnsEnabled by viewModel.multipleAddOnsEnabled.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val busy by viewModel.isBusy.collectAsStateWithLifecycle()
    val businessDay by viewModel.businessDay.collectAsStateWithLifecycle()
    val session by viewModel.session.collectAsStateWithLifecycle()
    val isOpen = businessDay != null && businessDay?.closedAt == null && businessDay?.stallId == session?.stallId
    val availability by viewModel.availability.collectAsStateWithLifecycle()
    val focusManager = LocalFocusManager.current
    val tiles = remember(catalog, products) { sellMenuTiles(catalog, products.map { it.id }.toSet()) }
    val linesByProduct = remember(cartLines) { cartLines.associateBy { it.product.id } }
    var optionTileKey by rememberSaveable { mutableStateOf<String?>(null) }
    val optionTile = tiles.firstOrNull { it.key == optionTileKey }
    var addOnProductId by rememberSaveable { mutableStateOf<String?>(null) }
    val addOnLine = addOnProductId?.let { linesByProduct[it] }
    val cartQuantity = cartLines.sumOf { it.quantity }
    val cartTotal = cartLines.sumOf { it.lineTotalCents }
    var showOrderSheet by rememberSaveable { mutableStateOf(false) }
    var cashInput by rememberSaveable { mutableStateOf("") }
    var showCheckoutConfirmation by rememberSaveable { mutableStateOf(false) }
    var showClearConfirmation by rememberSaveable { mutableStateOf(false) }
    val cashCents = cashInput.toCentsOrNull()
    val changeCents = cashCents?.minus(cartTotal)?.takeIf { it >= 0 }

    LaunchedEffect(Unit) { viewModel.syncToIms() }
    BackHandler(enabled = focusMode && optionTile == null && addOnLine == null && !showOrderSheet && !showCheckoutConfirmation && !showClearConfirmation) {
        onToggleFocusMode()
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        bottomBar = {
            if (cartLines.isNotEmpty()) {
                Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 12.dp) {
                    Button(
                        onClick = {
                            focusManager.clearFocus()
                            showOrderSheet = true
                        },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).height(56.dp),
                        shape = MaterialTheme.shapes.medium,
                    ) {
                        Text("Cart", modifier = Modifier.weight(1f))
                        Text(
                            "$cartQuantity ${if (cartQuantity == 1) "item" else "items"}  ·  ${formatMoney(cartTotal)}",
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                        Spacer(Modifier.width(8.dp))
                        PosIcon(PosSymbol.ChevronUp)
                    }
                }
            }
        },
    ) { insets ->
        Column(
            modifier = Modifier.fillMaxSize().padding(insets).padding(top = 4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                ScreenHeader(
                    title = "Sell",
                    subtitle = if (focusMode) "Focus mode" else null,
                    trailing = {
                        if (isOpen) {
                            TextButton(onClick = onToggleFocusMode) {
                                Text(if (focusMode) "Exit focus" else "Focus screen")
                            }
                        }
                    },
                )
            }
            OutlinedTextField(
                value = query,
                onValueChange = viewModel::setQuery,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                label = { Text("Search products") },
                leadingIcon = { PosIcon(PosSymbol.Search) },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
            )
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(selected = selectedCategory == null && selectedServing == null, onClick = { viewModel.setCategory(null) }, label = { Text("All") })
                ServingFilter.entries.forEach { serving ->
                    FilterChip(
                        selected = selectedServing == serving,
                        onClick = { viewModel.setServing(if (selectedServing == serving) null else serving) },
                        label = { Text(serving.label) },
                    )
                }
                categories.filterNot { it.equals("Cup", true) || it.equals("Cups", true) || it.equals("Cone", true) || it.equals("Cones", true) }.forEach { category ->
                    FilterChip(
                        selected = selectedCategory == category,
                        onClick = { viewModel.setCategory(if (selectedCategory == category) null else category) },
                        label = { Text(category) },
                    )
                }
            }
            if (!isOpen) {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    Text("Open the operating day to start a sale.", style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = onOperatingDay) { Text("Operating day") }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                com.icecreampost.pos.ui.component.SyncStatusLine(viewModel, Modifier.weight(1f))
                Text(
                    "${tiles.size} ${if (tiles.size == 1) "product" else "products"}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (optionTile == null && !showOrderSheet) {
                error?.let { ErrorMessage(it, Modifier.padding(horizontal = 16.dp)) }
            }
            if (tiles.isEmpty()) {
                EmptyCatalog(query = query, modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp))
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 140.dp),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    gridItems(tiles, key = { it.key }) { tile ->
                        ProductTile(
                            tile = tile,
                            linesByProduct = linesByProduct,
                            onAdd = { product ->
                                focusManager.clearFocus()
                                viewModel.addToCart(product)
                            },
                            onChoose = {
                                focusManager.clearFocus()
                                viewModel.dismissError()
                                optionTileKey = tile.key
                            },
                            onRemove = { productId ->
                                viewModel.removeFromCart(productId)
                                viewModel.dismissError()
                            },
                            onAddOns = { productId ->
                                focusManager.clearFocus()
                                addOnProductId = productId
                            },
                            addOnsEnabled = addOnsEnabled,
                            availability = availability,
                            busy = busy || !isOpen,
                        )
                    }
                }
            }
        }
    }

    if (optionTile != null) {
        key(optionTile.key) {
            SellOptionsSheet(
                tile = optionTile,
                availability = availability,
                addOnsEnabled = addOnsEnabled,
                multipleAddOnsEnabled = multipleAddOnsEnabled,
                enabled = isOpen && !busy,
                error = error,
                onDismiss = {
                    viewModel.dismissError()
                    optionTileKey = null
                },
                onSelectionChange = viewModel::dismissError,
                onAdd = { product, addOnQuantity, quantity ->
                    if (optionTileKey != null && viewModel.addToCart(product, addOnQuantity, quantity)) {
                        optionTileKey = null
                    }
                },
            )
        }
    }

    if (addOnLine != null) {
        SellAddOnsDialog(
            line = addOnLine,
            maximum = addOnLimit(addOnLine.quantity, addOnsEnabled, multipleAddOnsEnabled),
            enabled = isOpen && !busy,
            onDismiss = { addOnProductId = null },
            onSave = { quantity ->
                viewModel.setAddOnQuantity(addOnLine.product.id, quantity)
                addOnProductId = null
            },
        )
    }

    if (showOrderSheet) {
        // Keep the payment surface fixed while the cashier scrolls the order or enters cash.
        Dialog(
            onDismissRequest = {},
            properties = DialogProperties(
                dismissOnBackPress = false,
                dismissOnClickOutside = false,
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
            ),
        ) {
            Box(
                modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
                contentAlignment = Alignment.BottomCenter,
            ) {
                Surface(
                    modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth().fillMaxHeight(0.94f),
                    color = MaterialTheme.colorScheme.background,
                    shape = MaterialTheme.shapes.extraLarge,
                ) {
                    OrderAndPaymentSheet(
                        lines = cartLines,
                        total = cartTotal,
                        cashInput = cashInput,
                        onCashInputChange = { cashInput = sanitizeCashInput(it) },
                        cashCents = cashCents,
                        changeCents = changeCents,
                        busy = busy,
                        error = error.takeUnless { showCheckoutConfirmation },
                        onDecrease = viewModel::removeFromCart,
                        onIncrease = { viewModel.addToCart(it) },
                        addOnsEnabled = addOnsEnabled,
                        multipleAddOnsEnabled = multipleAddOnsEnabled,
                        onSetAddOnQuantity = viewModel::setAddOnQuantity,
                        canIncrease = { product ->
                            isOpen && !busy && (availability[product.id]?.additionalPortions ?: 0) > 0
                        },
                        canComplete = isOpen && !busy,
                        onClear = { showClearConfirmation = true },
                        onComplete = {
                            if (isOpen) {
                                viewModel.dismissError()
                                showCheckoutConfirmation = true
                            }
                        },
                        onBack = {
                            if (!busy) {
                                if (cartLines.isEmpty()) cashInput = ""
                                showOrderSheet = false
                            }
                        },
                    )
                }
            }
        }
    }

    if (showCheckoutConfirmation) {
        AlertDialog(
            onDismissRequest = { if (!busy) showCheckoutConfirmation = false },
            title = { Text("Complete this sale?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Total ${formatMoney(cartTotal)} · Cash ${formatMoney(cashCents ?: 0)} · Change ${formatMoney(changeCents ?: 0)}")
                    error?.let { ErrorMessage(it) }
                }
            },
            dismissButton = {
                TextButton(onClick = { showCheckoutConfirmation = false }, enabled = !busy) { Text("Go back") }
            },
            confirmButton = {
                Button(
                    onClick = {
                        cashCents?.let { received ->
                            viewModel.checkout(received) {
                                showCheckoutConfirmation = false
                                showOrderSheet = false
                                cashInput = ""
                                onSaleComplete()
                            }
                        }
                    },
                    enabled = isOpen && !busy && cashCents != null && cashCents >= cartTotal && cartLines.isNotEmpty(),
                ) { Text(if (busy) "Saving…" else "Confirm sale") }
            },
        )
    }

    if (showClearConfirmation) {
        AlertDialog(
            onDismissRequest = { showClearConfirmation = false },
            title = { Text("Clear this order?") },
            text = { Text("All $cartQuantity items will be removed. This cannot be undone.") },
            dismissButton = { TextButton(onClick = { showClearConfirmation = false }) { Text("Keep order") } },
            confirmButton = {
                Button(colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error), onClick = {
                    viewModel.clearCart()
                    viewModel.dismissError()
                    cashInput = ""
                    showClearConfirmation = false
                }) { Text("Clear order") }
            },
        )
    }
}

@Composable
private fun ProductTile(
    tile: SellMenuTile,
    linesByProduct: Map<String, CartLine>,
    onAdd: (ProductEntity) -> Unit,
    onChoose: () -> Unit,
    onRemove: (String) -> Unit,
    onAddOns: (String) -> Unit,
    addOnsEnabled: Boolean,
    availability: Map<String, MenuAvailability>,
    busy: Boolean,
) {
    val options = tile.options
    val product = options.firstOrNull()?.product ?: tile.cover
    val title = tile.title
    val status = availability[product.id]
    val stockChecked = options.any { availability[it.product.id] != null }
    val canAdd = options.any { (availability[it.product.id]?.additionalPortions ?: 0) > 0 }
    val directLine = linesByProduct[product.id].takeUnless { tile.needsPicker }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SubcomposeAsyncImage(
                model = options.firstNotNullOfOrNull { it.product.imageUrl } ?: tile.cover.imageUrl,
                contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().height(96.dp).clip(MaterialTheme.shapes.small),
                loading = { ProductImagePlaceholder() }, error = { ProductImagePlaceholder() },
            )
            Text(title, style = MaterialTheme.typography.titleSmall, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!tile.needsPicker && options.single().label != title) {
                Text(options.single().label, style = MaterialTheme.typography.labelSmall)
            }
            if (options.isNotEmpty()) {
                Text(optionPriceLabel(options),
                    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            }
            Text(
                when {
                    options.isEmpty() -> "Flavor setup needed"
                    options.size == 1 -> menuAvailabilityLabel(status, product.unitsInStock)
                    canAdd -> "${options.size} options"
                    !stockChecked -> "Checking stock…"
                    else -> "Options unavailable"
                },
                style = MaterialTheme.typography.labelSmall,
                color = when {
                    options.isEmpty() -> MaterialTheme.colorScheme.error
                    !stockChecked -> MaterialTheme.colorScheme.onSurfaceVariant
                    !canAdd -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.secondary
                })
            if (directLine == null) {
                val action = when {
                    tile.requiresFlavor -> "Choose flavor"
                    tile.needsPicker -> "Choose options"
                    else -> "Add"
                }
                Button(
                    onClick = { if (tile.needsPicker) onChoose() else onAdd(product) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics {
                        contentDescription = if (tile.needsPicker) "$action for $title" else "Add $title"
                    },
                    enabled = !busy && if (tile.needsPicker) stockChecked || options.isEmpty() else canAdd,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                ) { Text(action) }
            } else {
                QuantityStepper(
                    quantity = directLine.quantity,
                    onDecrease = { onRemove(product.id) },
                    onIncrease = { onAdd(product) },
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                    canIncrease = !busy && canAdd,
                    canDecrease = !busy,
                    quantityLabel = "quantity of ${product.receiptName}",
                )
                if (addOnsEnabled || directLine.addOnQuantity > 0) {
                    TextButton(
                        onClick = { onAddOns(product.id) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics {
                            contentDescription = "Add-ons for $title, ${directLine.addOnQuantity} selected"
                        },
                        enabled = !busy,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                    ) {
                        Text(if (directLine.addOnQuantity == 0) "Add-ons" else "Add-ons (${directLine.addOnQuantity})")
                    }
                }
            }
            if (tile.needsPicker) {
                options.forEach { option ->
                    val line = linesByProduct[option.product.id] ?: return@forEach
                    Text(option.label, style = MaterialTheme.typography.labelMedium)
                    QuantityStepper(
                        quantity = line.quantity,
                        onDecrease = { onRemove(option.product.id) },
                        onIncrease = { onAdd(option.product) },
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                        canIncrease = !busy && (availability[option.product.id]?.additionalPortions ?: 0) > 0,
                        canDecrease = !busy,
                        quantityLabel = "quantity of $title, ${option.label}",
                    )
                }
            }
        }
    }
}

internal fun menuAvailabilityLabel(availability: MenuAvailability?, ownStock: Double): String = when {
    availability == null -> "Checking stock…"
    availability.additionalPortions > 0 -> "In stock"
    availability.invalidRecipe -> "Unavailable · Ask your manager to check the recipe"
    availability.limitingIngredients.isNotEmpty() -> "Sold out · Need ${availability.limitingIngredients.joinToString()}"
    availability.limitedByCart -> "No more for this order"
    !availability.hasRecipe && ownStock < 1 -> "Sold out · No full units left"
    else -> "Sold out · Check inventory"
}

@Composable
private fun OrderAndPaymentSheet(
    lines: List<CartLine>,
    total: Long,
    cashInput: String,
    onCashInputChange: (String) -> Unit,
    cashCents: Long?,
    changeCents: Long?,
    busy: Boolean,
    error: String?,
    onDecrease: (String) -> Unit,
    onIncrease: (ProductEntity) -> Unit,
    addOnsEnabled: Boolean,
    multipleAddOnsEnabled: Boolean,
    onSetAddOnQuantity: (String, Int) -> Unit,
    canIncrease: (ProductEntity) -> Boolean,
    canComplete: Boolean,
    onClear: () -> Unit,
    onComplete: () -> Unit,
    onBack: () -> Unit,
) {
    BoxWithConstraints(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        val compact = maxHeight < 540.dp || LocalDensity.current.fontScale >= 1.3f
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack, enabled = !busy) { Text("Back") }
                Text(
                    "Payment",
                    modifier = Modifier.weight(1f).semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                )
                if (lines.isNotEmpty()) TextButton(onClick = onClear, enabled = !busy) { Text("Clear") }
            }
            if (lines.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Order is empty", style = MaterialTheme.typography.titleMedium)
                        Text("Go back to add products to this order.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            } else {
                val cashEntry: @Composable () -> Unit = {
                    CashEntry(total, cashInput, onCashInputChange, cashCents, changeCents, busy, error)
                }
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(lines, key = { it.product.id }) { line ->
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Column(Modifier.weight(1f)) {
                                    Text(line.product.receiptName, style = MaterialTheme.typography.titleSmall)
                                    Text(formatMoney(line.lineTotalCents) + " · " + formatMoney(line.product.priceCents) + " each",
                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                QuantityStepper(line.quantity, { onDecrease(line.product.id) }, { onIncrease(line.product) },
                                    canIncrease = canIncrease(line.product), canDecrease = !busy,
                                    quantityLabel = "quantity of ${line.product.receiptName}")
                            }
                            if (addOnsEnabled || line.addOnQuantity > 0) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        "Add-on · ${formatMoney(ADD_ON_PRICE_CENTS)} each",
                                        modifier = Modifier.weight(1f),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    QuantityStepper(
                                        quantity = line.addOnQuantity,
                                        onDecrease = { onSetAddOnQuantity(line.product.id, line.addOnQuantity - 1) },
                                        onIncrease = { onSetAddOnQuantity(line.product.id, line.addOnQuantity + 1) },
                                        canDecrease = !busy && line.addOnQuantity > 0,
                                        canIncrease = canComplete && line.addOnQuantity <
                                            addOnLimit(line.quantity, addOnsEnabled, multipleAddOnsEnabled),
                                        quantityLabel = "add-ons for ${line.product.receiptName}",
                                    )
                                }
                            }
                            androidx.compose.material3.HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                    if (compact) item { cashEntry() }
                }
                if (!compact) cashEntry()
                Button(
                    onClick = onComplete,
                    enabled = canComplete && cashCents != null && cashCents >= total,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Text(if (busy) "Saving…" else "Review sale")
                }
            }
        }
    }
}

@Composable
private fun CashEntry(
    total: Long,
    cashInput: String,
    onCashInputChange: (String) -> Unit,
    cashCents: Long?,
    changeCents: Long?,
    busy: Boolean,
    error: String?,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        androidx.compose.material3.HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Total " + formatMoney(total), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = { onCashInputChange(total.toPesoInput()) }, enabled = !busy) { Text("Exact amount") }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Cash received", style = MaterialTheme.typography.bodySmall)
                Text("₱" + cashInput.ifBlank { "0.00" }, style = MaterialTheme.typography.titleLarge)
            }
            Text(
                when {
                    changeCents != null -> "Change " + formatMoney(changeCents)
                    cashCents != null -> "Due " + formatMoney(total - cashCents)
                    else -> "Change —"
                },
                style = MaterialTheme.typography.titleMedium,
                color = if (cashCents != null && cashCents < total) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.End,
            )
        }
        NumericCashKeypad(enabled = !busy, onKey = { onCashInputChange(updateCashInput(cashInput, it)) })
        error?.let { ErrorMessage(it) }
    }
}

@Composable
private fun NumericCashKeypad(enabled: Boolean, onKey: (String) -> Unit) {
    val rows = listOf(
        listOf("1", "2", "3"),
        listOf("4", "5", "6"),
        listOf("7", "8", "9"),
        listOf(".", "0", "⌫"),
    )
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        rows.forEach { keys ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                keys.forEach { key ->
                    OutlinedButton(
                        onClick = { onKey(key) },
                        enabled = enabled,
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = MaterialTheme.shapes.medium,
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        Text(key, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { contentDescription = if (key == "⌫") "Delete last digit" else if (key == ".") "Decimal point" else key })
                    }
                }
            }
        }
    }
}

internal fun updateCashInput(current: String, key: String): String = when (key) {
    "⌫" -> current.dropLast(1)
    "." -> when {
        current.contains('.') -> current
        current.isBlank() -> "0."
        else -> "$current."
    }
    else -> {
        if (key.length != 1 || !key[0].isDigit()) current
        else if (current.substringBefore('.').length >= 8 && !current.contains('.')) current
        else if (current.contains('.') && current.substringAfter('.').length >= 2) current
        else if (current == "0") key
        else current + key
    }
}

private fun Long.toPesoInput(): String = String.format(Locale.US, "%.2f", this / 100.0)

@Composable
internal fun ErrorMessage(message: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.errorContainer,
        shape = MaterialTheme.shapes.small,
    ) {
        Text(message, modifier = Modifier.padding(12.dp), color = MaterialTheme.colorScheme.onErrorContainer)
    }
}

@Composable
private fun EmptyCatalog(query: String, modifier: Modifier = Modifier) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (query.isBlank()) "No products yet" else "No matches found", style = MaterialTheme.typography.titleLarge)
            Text(
                if (query.isBlank()) "Sync this device after products are added in the IMS."
                else "Try a different product name or choose another category.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun sanitizeCashInput(value: String): String =
    value.filter { it.isDigit() || it == '.' }.let { filtered ->
        val parts = filtered.split('.', limit = 2)
        if (parts.size == 2) "${parts[0]}.${parts[1].take(2)}" else parts[0]
    }

@Composable
internal fun ProductImagePlaceholder() {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxSize()) {
        Box(contentAlignment = Alignment.Center) {
            Text("🍦", style = MaterialTheme.typography.headlineMedium)
        }
    }
}
