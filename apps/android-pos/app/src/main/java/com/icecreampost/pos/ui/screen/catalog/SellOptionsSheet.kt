package com.icecreampost.pos.ui.screen.catalog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import coil.compose.SubcomposeAsyncImage
import com.icecreampost.pos.data.local.entity.ProductEntity
import com.icecreampost.pos.domain.model.ADD_ON_PRICE_CENTS
import com.icecreampost.pos.domain.model.CartLine
import com.icecreampost.pos.domain.model.MenuAvailability
import com.icecreampost.pos.domain.model.receiptName
import com.icecreampost.pos.ui.component.QuantityStepper
import com.icecreampost.pos.ui.component.formatMoney

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun SellOptionsSheet(
    tile: SellMenuTile,
    availability: Map<String, MenuAvailability>,
    addOnsEnabled: Boolean,
    multipleAddOnsEnabled: Boolean,
    enabled: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onSelectionChange: () -> Unit,
    onAdd: (ProductEntity, Int, Int) -> Unit,
) {
    val options = tile.options
    val optionsBySize = options.groupBy { it.size ?: "Standard" }.toSortedMap(
        compareBy<String> { it.substringBefore(' ').toIntOrNull() ?: Int.MAX_VALUE }.thenBy { it },
    )
    var selectedSize by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedOptionId by rememberSaveable { mutableStateOf<String?>(null) }
    val size = optionsBySize.keys.singleOrNull() ?: selectedSize?.takeIf { it in optionsBySize }
    val flavors = if (tile.requiresFlavor) options else size?.let { optionsBySize[it] }.orEmpty()
    val showFlavor = tile.requiresFlavor || options.any { it.flavor != null } || optionsBySize.values.any { it.size > 1 }
    val selected = flavors.firstOrNull { it.product.id == selectedOptionId }?.product
        ?: flavors.singleOrNull()?.product?.takeUnless { tile.requiresFlavor }
    var requestedQuantity by rememberSaveable(selected?.id) { mutableIntStateOf(1) }
    var requestedAddOns by rememberSaveable(selected?.id) { mutableIntStateOf(0) }
    val stock = selected?.let { availability[it.id] }
    val available = stock?.additionalPortions ?: 0
    val quantity = requestedQuantity.coerceIn(1, available.coerceAtLeast(1))
    val maximumAddOns = addOnLimit(quantity, addOnsEnabled, multipleAddOnsEnabled)
    val addOnQuantity = requestedAddOns.coerceAtMost(maximumAddOns)
    val lineTotal = selected?.let { it.priceCents * quantity + ADD_ON_PRICE_CENTS * addOnQuantity }
    val image = selected?.imageUrl ?: flavors.firstNotNullOfOrNull { it.product.imageUrl }
        ?: options.firstNotNullOfOrNull { it.product.imageUrl } ?: tile.cover.imageUrl
    val missingFlavors = tile.missingFlavors

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = null,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (image != null) {
                        SubcomposeAsyncImage(
                            model = image,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(64.dp).clip(MaterialTheme.shapes.medium),
                            loading = { ProductImagePlaceholder() },
                            error = { ProductImagePlaceholder() },
                        )
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            tile.title,
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.semantics { heading() },
                        )
                        if (options.isNotEmpty()) {
                            Text(
                                selected?.let { "${formatMoney(it.priceCents)} each" } ?: optionPriceLabel(options),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                }

                if (optionsBySize.size > 1) {
                    Column {
                        Text("Size", style = MaterialTheme.typography.titleSmall)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            optionsBySize.forEach { (label, variants) ->
                                VariantChip(
                                    label = label,
                                    price = optionPriceLabel(variants),
                                    selected = label == size,
                                    unavailable = variants.all { availability[it.product.id]?.additionalPortions == 0 },
                                    onClick = {
                                        if (label != size) {
                                            selectedSize = label
                                            selectedOptionId = null
                                            onSelectionChange()
                                        }
                                    },
                                )
                            }
                        }
                    }
                }

                if (showFlavor) {
                    Column {
                        Text("Flavor", style = MaterialTheme.typography.titleSmall)
                        Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
                            if (size == null && !tile.requiresFlavor) {
                                Text(
                                    "Choose a size to see flavors.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } else {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    flavors.forEach { option ->
                                        VariantChip(
                                            label = option.flavor ?: option.product.name,
                                            price = formatMoney(option.product.priceCents),
                                            selected = option.product.id == selected?.id,
                                            unavailable = availability[option.product.id]?.additionalPortions == 0,
                                            onClick = {
                                                if (option.product.id != selected?.id) {
                                                    selectedOptionId = option.product.id
                                                    onSelectionChange()
                                                }
                                            },
                                        )
                                    }
                                    missingFlavors.forEach { flavor ->
                                        VariantChip(
                                            label = flavor,
                                            price = "Not set up",
                                            selected = false,
                                            unavailable = false,
                                            enabled = false,
                                            onClick = {},
                                        )
                                    }
                                }
                            }
                        }
                        if (missingFlavors.isNotEmpty()) {
                            Text(
                                "Ask your manager to add the missing flavors in the owner website.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                HorizontalDivider()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Quantity", style = MaterialTheme.typography.titleSmall)
                        val stockLabel = when {
                            selected != null && available in 1 until Int.MAX_VALUE -> "$available available"
                            selected != null -> menuAvailabilityLabel(stock, selected.unitsInStock)
                            size == null && !showFlavor -> "Choose a size to continue."
                            size != null -> "Choose a flavor to continue."
                            else -> null
                        }
                        stockLabel?.let {
                            Text(
                                it,
                                color = if (stock?.additionalPortions == 0) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            )
                        }
                    }
                    QuantityStepper(
                        quantity = quantity,
                        onDecrease = {
                            requestedQuantity = quantity - 1
                            requestedAddOns = addOnQuantity.coerceAtMost(
                                addOnLimit(requestedQuantity, addOnsEnabled, multipleAddOnsEnabled),
                            )
                            onSelectionChange()
                        },
                        onIncrease = {
                            requestedQuantity = quantity + 1
                            onSelectionChange()
                        },
                        canDecrease = enabled && quantity > 1,
                        canIncrease = enabled && quantity < available,
                        quantityLabel = "serving quantity",
                    )
                }
                if (addOnsEnabled) {
                    AddOnStepper(
                        quantity = addOnQuantity,
                        maximum = maximumAddOns,
                        enabled = enabled && available > 0,
                        onChange = {
                            requestedAddOns = it
                            onSelectionChange()
                        },
                    )
                }
            }

            error?.let { ErrorMessage(it) }
            Button(
                onClick = { selected?.let { onAdd(it, addOnQuantity, quantity) } },
                enabled = enabled && selected != null && available > 0,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                shape = MaterialTheme.shapes.medium,
            ) {
                Text(lineTotal?.let { "Add to cart · ${formatMoney(it)}" } ?: "Add to cart")
            }
        }
    }
}

@Composable
internal fun SellAddOnsDialog(
    line: CartLine,
    maximum: Int,
    enabled: Boolean,
    onDismiss: () -> Unit,
    onSave: (Int) -> Unit,
) {
    var requested by rememberSaveable(line.product.id) { mutableIntStateOf(line.addOnQuantity) }
    val quantity = requested.coerceAtMost(maxOf(maximum, line.addOnQuantity))
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(line.product.receiptName) },
        text = {
            AddOnStepper(
                quantity = quantity,
                maximum = maxOf(maximum, line.addOnQuantity),
                enabled = enabled,
                onChange = { requested = it },
            )
        },
        confirmButton = {
            Button(onClick = { onSave(quantity) }, enabled = enabled) { Text("Save add-ons") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun AddOnStepper(quantity: Int, maximum: Int, enabled: Boolean, onChange: (Int) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text("Add-ons", style = MaterialTheme.typography.titleSmall)
            Text("${formatMoney(ADD_ON_PRICE_CENTS)} each", style = MaterialTheme.typography.bodySmall)
        }
        QuantityStepper(
            quantity = quantity,
            onDecrease = { onChange(quantity - 1) },
            onIncrease = { onChange(quantity + 1) },
            canDecrease = enabled && quantity > 0,
            canIncrease = enabled && quantity < maximum,
            quantityLabel = "add-ons",
        )
    }
}

internal fun addOnLimit(servings: Int, enabled: Boolean, multipleEnabled: Boolean): Int = when {
    !enabled -> 0
    multipleEnabled -> Int.MAX_VALUE
    else -> servings
}

@Composable
private fun VariantChip(
    label: String,
    price: String,
    selected: Boolean,
    unavailable: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.heightIn(min = 48.dp),
        label = {
            Column(Modifier.padding(vertical = 4.dp)) {
                Text(label, style = MaterialTheme.typography.labelLarge)
                Text(
                    if (unavailable) "$price · Unavailable" else price,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        },
    )
}

internal fun optionPriceLabel(options: List<SellMenuOption>): String {
    val lowest = options.minOf { it.product.priceCents }
    return if (options.all { it.product.priceCents == lowest }) formatMoney(lowest) else "From ${formatMoney(lowest)}"
}
