package com.icecreampost.pos.ui.screen.catalog

import com.icecreampost.pos.data.local.entity.ProductEntity
import com.icecreampost.pos.domain.model.servingLabel
import java.util.Locale

internal data class SellMenuOption(
    val product: ProductEntity,
    val size: String?,
    val flavor: String?,
) {
    val label: String get() = listOfNotNull(size, flavor).joinToString(" · ").ifEmpty { product.name }
}

internal data class SellMenuTile(
    val key: String,
    val title: String,
    val cover: ProductEntity,
    val options: List<SellMenuOption>,
    val requiredFlavors: List<String>,
) {
    val requiresFlavor: Boolean get() = requiredFlavors.isNotEmpty()
    val needsPicker: Boolean get() = requiresFlavor || options.size > 1
    val missingFlavors: List<String> get() = requiredFlavors.filterNot { flavor -> options.any { it.flavor == flavor } }
}

internal fun sellMenuTiles(catalog: List<ProductEntity>, matchingIds: Set<String>): List<SellMenuTile> = catalog
    .filter { it.isSellable && it.productType == "sellable" && it.deletedAt == null }
    .map { product ->
        val named = namedFlavorTile(product)
        val groupName = product.menuGroup?.trim()?.takeIf { it.isNotEmpty() }
        val groupKey = named?.title?.let { "flavors:${it.menuWords()}" }
            ?: groupName?.let { "menu:${it.lowercase(Locale.ROOT)}" }
            ?: "product:${product.id}"
        SellMenuTile(
            key = "${product.stallId}:$groupKey",
            title = named?.title ?: groupName ?: product.name,
            cover = product,
            options = listOf(SellMenuOption(
                product = product,
                size = product.servingLabel.takeIf { named == null },
                flavor = if (named != null) named.flavor else product.flavorName.takeIf { groupName != null },
            )),
            requiredFlavors = named?.requiredFlavors.orEmpty(),
        )
    }
    .groupBy { it.key }
    .mapNotNull { (_, variants) ->
        val tile = variants.first()
        val options = variants.flatMap { it.options }
        val matches = options.filter { it.product.id in matchingIds }
        if (matches.isEmpty()) return@mapNotNull null
        val choices = if (tile.requiresFlavor) options
            .filter { it.flavor in tile.requiredFlavors }
            .sortedBy { tile.requiredFlavors.indexOf(it.flavor) }
        else matches
        tile.copy(options = choices)
    }

private data class NamedFlavorTile(val title: String, val requiredFlavors: List<String>, val flavor: String?)

private val friesNames = setOf("potato fries combo", "fries combo")
private val sodaNames = setOf("soda float", "soda floats")
private val friesFlavors = listOf("Sour Cheese", "Sour Cream")
private val sodaFlavors = listOf("Coke", "Sprite")
private val coneFlavors = listOf("Vanilla", "Ube", "Mix")
private val coneSizes = listOf("Small", "Medium")
private val wordBoundary = Regex("[^a-z0-9]+")

private fun namedFlavorTile(product: ProductEntity): NamedFlavorTile? {
    val name = product.name.menuWords()
    val group = product.menuGroup?.menuWords().orEmpty()
    val menu = group.ifEmpty { name }

    val friesFlavor = product.matchFlavor(friesFlavors)
    if (menu in friesNames || friesFlavor != null && menu.hasLabel("fries") && menu.hasLabel("combo")) {
        return NamedFlavorTile("Potato Fries Combo", friesFlavors, friesFlavor)
    }

    val drink = product.matchFlavor(sodaFlavors)
    if (menu in sodaNames || drink != null && (menu.hasLabel("float") || menu.hasLabel("floats")) &&
        !menu.hasLabel("fruit") && (group.isEmpty() || menu.hasLabel("soda"))
    ) {
        return NamedFlavorTile("Soda Float", sodaFlavors, drink)
    }

    val cone = product.servingType == "cone" ||
        (product.servingType == null && (name.hasLabel("cone") || name.hasLabel("ice cream twirl")))
    if (cone && (name.hasLabel("twirl") || group.hasLabel("twirl"))) {
        val sizeLabel = product.servingSize?.menuWords()
        val size = coneSizes.singleOrNull {
            val label = it.menuWords()
            sizeLabel == label || sizeLabel == "$label cone" ||
                (sizeLabel == null && (name.hasLabel(label) || group.hasLabel(label)))
        }
        val flavor = product.matchFlavor(coneFlavors)
        if (size != null) {
            val label = size.menuWords()
            val baseNames = setOf("$label cone twirl", "$label ice cream twirl", "$label ice cream cone twirl")
            if (flavor != null || name in baseNames || group in baseNames || group in setOf("cone twirl", "ice cream twirl")) {
                return NamedFlavorTile("$size Cone Twirl", coneFlavors, flavor)
            }
        }
    }
    return null
}

private fun ProductEntity.matchFlavor(choices: List<String>): String? {
    val flavor = flavorName?.flavorWords()
    val nameWords = name.flavorWords()
    return choices.firstOrNull { flavor == it.menuWords() }
        ?: choices.singleOrNull { nameWords.hasLabel(it.menuWords()) }
}

private fun String.menuWords(): String = lowercase(Locale.ROOT).replace(wordBoundary, " ").trim()

private fun String.flavorWords(): String = " ${menuWords()} "
    .replace(" coca cola ", " coke ")
    .replace(" mixed ", " mix ")
    .replace(" vanila ", " vanilla ")
    .trim()

private fun String.hasLabel(label: String): Boolean = " $label " in " $this "
