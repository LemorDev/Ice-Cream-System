package com.icecreampost.pos.ui

import androidx.lifecycle.ViewModelStore
import com.icecreampost.pos.data.local.dao.SyncStateDao
import com.icecreampost.pos.data.local.dao.InventoryLedgerDao
import com.icecreampost.pos.data.local.entity.AppSessionEntity
import com.icecreampost.pos.data.repository.*
import io.mockk.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import com.icecreampost.pos.data.local.entity.ProductEntity
import com.icecreampost.pos.data.local.entity.ProductRecipeEntity
import com.icecreampost.pos.data.local.entity.SyncStateEntity
import com.icecreampost.pos.domain.model.MULTIPLE_ADD_ON_CATALOG_STATUS
import com.icecreampost.pos.ui.component.ServingFilter
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.Assert.*
import java.util.UUID

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class PosViewModelPresentationTest {
    private val checkout = mockk<CheckoutRepository>(relaxed = true)
    private val products = mockk<ProductRepository>()
    private val sessions = mockk<SessionRepository>(relaxed = true)
    private val sync = mockk<SyncRepository>(relaxed = true)
    private val state = mockk<SyncStateDao>()
    private val days = mockk<BusinessDayRepository>()
    private val reversals = mockk<SaleReversalRepository>()
    private val ledger = mockk<InventoryLedgerDao>()
    private val store = ViewModelStore()
    private lateinit var model: PosViewModel
    private val catalog = MutableStateFlow<List<ProductEntity>>(emptyList())
    private val recipes = MutableStateFlow<List<ProductRecipeEntity>>(emptyList())

    @Before fun setup() {
        Dispatchers.setMain(StandardTestDispatcher())
        every { sessions.observeSession() } returns flowOf(null)
        coEvery { sessions.restoreStoredSession(allowExpiredForOfflineWork = true) } returns null
        every { products.observeProducts() } returns catalog
        every { products.observeRecipes() } returns recipes
        every { checkout.observeTransactions() } returns flowOf(emptyList())
        every { state.observe(any()) } returns flowOf(null)
        every { sync.observeSyncState() } returns flowOf(null)
        every { days.observeLatest() } returns flowOf(null)
        every { days.observeDeductions() } returns flowOf(emptyList())
        every { reversals.observeAll() } returns flowOf(emptyList())
        every { ledger.observeActive() } returns flowOf(emptyList())
        createModel()
    }

    private fun createModel() {
        model = PosViewModel(mockk(relaxed = true), mockk<PowderPackRepository>(relaxed = true), ledger,
            products, checkout, sessions, sync, state, days, reversals, mockk(relaxed = true))
        store.put("pos", model)
    }

    @After fun cleanup() { store.clear(); Dispatchers.resetMain() }

    private fun TestScope.addProductToCart(): ProductEntity {
        val product = ProductEntity(id = "vanilla", name = "Vanilla", category = "Ice cream",
            priceCents = 4000, unitsInStock = 10.0, updatedAt = "2026-10-01")
        catalog.value = listOf(product)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.products.collect() }
        runCurrent()
        model.addToCart(product)
        return product
    }

    @Test fun `serving filters use recipes keep search and reset when selecting a category`() = runTest {
        fun product(id: String, name: String, category: String, type: String = "sellable") = ProductEntity(
            id = id, name = name, category = category, priceCents = 4000, unitsInStock = 10.0,
            updatedAt = "2026-10-01", productType = type, isSellable = type == "sellable")
        catalog.value = listOf(product("vanilla", "Vanilla", "Ice cream"), product("chocolate", "Chocolate cone", "Ice cream"),
            product("cup", "Sundae cup", "Packaging", "packaging"), product("deleted", "Deleted cup", "Ice cream").copy(deletedAt = "today"))
        recipes.value = listOf(ProductRecipeEntity("recipe", "stall", "vanilla", "cup", 1.0, "2026-10-01"))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.filteredProducts.collect() }
        runCurrent()
        model.setServing(ServingFilter.CUP)
        runCurrent()
        assertEquals(listOf("vanilla"), model.filteredProducts.value.map { it.id })
        model.setQuery("chocolate")
        runCurrent()
        assertTrue(model.filteredProducts.value.isEmpty())
        model.setServing(ServingFilter.CONE)
        runCurrent()
        assertEquals(listOf("chocolate"), model.filteredProducts.value.map { it.id })
        model.setQuery("")
        model.setCategory("Ice cream")
        runCurrent()
        assertNull(model.serving.value)
        assertEquals(2, model.filteredProducts.value.size)
        model.setServing(ServingFilter.CUP)
        model.setCategory(null)
        runCurrent()
        assertNull(model.serving.value)
        assertEquals(2, model.filteredProducts.value.size)
    }

    @Test fun `configured quantity uses the selected size price and reserves all servings together`() = runTest {
        val session = AppSessionEntity(
            userId = "cashier", stallId = "stall", deviceId = "device", credentialRef = "credential",
            displayName = "Cashier", role = "cashier", isActivated = true, transferReady = true,
        )
        every { sessions.observeSession() } returns flowOf(session)
        coEvery { sessions.restoreStoredSession(allowExpiredForOfflineWork = true) } returns session
        every { state.observe("catalog-revision:device") } returns flowOf(
            SyncStateEntity("catalog-revision:device", "1", status = MULTIPLE_ADD_ON_CATALOG_STATUS),
        )
        createModel()
        val small = ProductEntity(
            id = "oreo-small", name = "Oreo 6 oz", category = "Cup", priceCents = 4000,
            unitsInStock = 3.0, updatedAt = "2026-10-01", menuGroup = "Oreo",
            servingType = "cup", servingSize = "6 oz", flavorName = "Vanilla",
        )
        val large = small.copy(id = "oreo-large", name = "Oreo 12 oz", servingSize = "12 oz", priceCents = 8000)
        catalog.value = listOf(small, large)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.cartLines.collect() }
        runCurrent()

        assertTrue(model.addToCart(large, addOnQuantity = 3, quantity = 2))
        assertFalse(model.addToCart(large, quantity = 2))
        runCurrent()
        val line = model.cartLines.value.single()
        assertEquals(large.id, line.product.id)
        assertEquals(2, line.quantity)
        assertEquals(3, line.addOnQuantity)
        assertEquals(17500L, line.lineTotalCents)

        assertTrue(model.addToCart(small))
        runCurrent()
        assertEquals(21500L, model.cartLines.value.sumOf { it.lineTotalCents })

        model.removeFromCart(large.id)
        model.setAddOnQuantity(large.id, 4)
        runCurrent()
        val updated = model.cartLines.value.first { it.product.id == large.id }
        assertEquals(1, updated.quantity)
        assertEquals(4, updated.addOnQuantity)
        assertEquals(10000L, updated.lineTotalCents)
    }

    @Test fun `sync in progress allows a local checkout and does not surface network error as a sale error`() = runTest {
        addProductToCart()
        val release = CompletableDeferred<Unit>()
        coEvery { sync.sync() } coAnswers { release.await(); throw java.io.IOException("Offline") }
        val saved = CheckoutReceipt("sale", "LOCAL-1", 4000, 5000, 1000)
        coEvery { checkout.checkout(any(), 5000, any()) } returns saved
        coEvery { checkout.getHistoricalReceipt("sale") } returns null
        runCurrent()
        model.syncToIms()
        runCurrent()
        assertTrue(model.isSyncing.value)
        assertFalse(model.isBusy.value)
        var complete = false
        model.checkout(5000) { complete = true }
        runCurrent()
        assertTrue(complete)
        assertEquals(saved, model.receipt.value)
        release.complete(Unit)
        runCurrent()
        assertFalse(model.isSyncing.value)
        assertNull(model.error.value)
        assertEquals("Offline", model.syncMessage.value)
        coVerify(exactly = 1) { checkout.checkout(any(), 5000, any()) }
    }

    @Test fun `receipt detail read failure cannot cause a committed checkout to fail`() = runTest {
        addProductToCart()
        val saved = CheckoutReceipt("sale", "LOCAL-1", 4000, 5000, 1000)
        coEvery { checkout.checkout(any(), 5000, any()) } returns saved
        coEvery { checkout.getHistoricalReceipt("sale") } throws IllegalStateException("Read unavailable")
        runCurrent()
        var complete = false
        model.checkout(5000) { complete = true }
        runCurrent()
        assertTrue(complete)
        assertNull(model.error.value)
        assertEquals(saved, model.receipt.value)
        assertNull(model.completedReceiptDetails.value)
    }

    @Test fun `retry keeps the cart checkout ID and a new cart gets its own ID`() = runTest {
        val product = addProductToCart()
        val ids = mutableListOf<UUID>()
        val saved = CheckoutReceipt("sale", "LOCAL-1", 4000, 5000, 1000)
        coEvery { checkout.checkout(any(), 5000, capture(ids)) } throws IllegalStateException("Try again") andThen saved

        model.checkout(5000) {}
        model.checkout(5000) { fail("Overlapping checkout should be ignored") }
        runCurrent()
        assertEquals("Try again", model.error.value)
        model.checkout(5000) {}
        runCurrent()
        model.checkout(5000) { fail("Completed cart should be empty") }
        runCurrent()

        model.addToCart(product)
        model.checkout(5000) {}
        runCurrent()
        assertEquals(3, ids.size)
        assertEquals(ids[0], ids[1])
        assertNotEquals(ids[1], ids[2])
    }
}
