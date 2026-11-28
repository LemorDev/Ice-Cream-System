package com.icecreampost.pos.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.icecreampost.pos.data.local.entity.AppSessionEntity
import com.icecreampost.pos.data.local.entity.ProductEntity
import com.icecreampost.pos.data.local.entity.TransactionEntity
import com.icecreampost.pos.data.local.entity.SyncStateEntity
import com.icecreampost.pos.data.local.dao.SyncStateDao
import com.icecreampost.pos.data.local.dao.InventoryLedgerDao
import com.icecreampost.pos.data.repository.CheckoutReceipt
import com.icecreampost.pos.data.repository.HistoricalReceipt
import com.icecreampost.pos.data.repository.CheckoutRepository
import com.icecreampost.pos.data.repository.ProductRepository
import com.icecreampost.pos.data.repository.SessionRepository
import com.icecreampost.pos.data.repository.FingerprintSignInRejectedException
import com.icecreampost.pos.data.repository.SyncRepository
import com.icecreampost.pos.data.repository.BusinessDayRepository
import com.icecreampost.pos.data.repository.SaleReversalRepository
import com.icecreampost.pos.data.local.entity.BusinessDayEntity
import com.icecreampost.pos.domain.model.CartLine
import com.icecreampost.pos.domain.model.CLOSING_COUNTS_CATALOG
import com.icecreampost.pos.domain.model.ClosingStockCount
import com.icecreampost.pos.domain.model.MULTIPLE_ADD_ON_CATALOG_STATUS
import com.icecreampost.pos.domain.model.additionalMenuPortions
import com.icecreampost.pos.domain.model.MenuAvailability
import com.icecreampost.pos.domain.model.menuAvailability
import com.icecreampost.pos.domain.model.receiptName
import com.icecreampost.pos.domain.model.supportsAddOns
import com.icecreampost.pos.ui.component.ServingFilter
import com.icecreampost.pos.ui.component.menuServings
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import javax.crypto.Cipher
import com.icecreampost.pos.security.FingerprintLoginStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

@HiltViewModel
class PosViewModel @Inject constructor(
    private val stockReceivingRepository: com.icecreampost.pos.data.repository.StockReceivingRepository,
    private val powderPackRepository: com.icecreampost.pos.data.repository.PowderPackRepository,
    private val inventoryLedgerDao: InventoryLedgerDao,
    private val productRepository: ProductRepository,
    private val checkoutRepository: CheckoutRepository,
    private val sessionRepository: SessionRepository,
    private val syncRepository: SyncRepository,
    private val syncStateDao: SyncStateDao,
    private val businessDayRepository: BusinessDayRepository,
    private val saleReversalRepository: SaleReversalRepository,
    private val fingerprintLoginStore: FingerprintLoginStore,
) : ViewModel() {
    private val unlockedCredentialRef = MutableStateFlow<String?>(null)
    private var lockedCredentialRef: String? = null
    private val _fingerprintEnabled = MutableStateFlow(fingerprintLoginStore.isEnabled)
    private val _posLocked = MutableStateFlow(false)
    private val _offerFingerprintSetup = MutableStateFlow(false)
    private val _offlineSignInDetails = MutableStateFlow<Pair<String, String>?>(null)
    private var appInForeground = true
    private var backgroundGeneration = 0L
    private var fingerprintAccountId = fingerprintLoginStore.signInAccountId?.takeIf { it.isNotBlank() }
    private val _fingerprintSignInAvailable = MutableStateFlow(fingerprintAccountId != null)
    val fingerprintEnabled = _fingerprintEnabled.asStateFlow()
    val fingerprintSignInAvailable = _fingerprintSignInAvailable.asStateFlow()
    val posLocked = _posLocked.asStateFlow()
    val offlineSignInDetails = _offlineSignInDetails.asStateFlow()
    val offerFingerprintSetup = _offerFingerprintSetup.asStateFlow()
    val session: StateFlow<AppSessionEntity?> = combine(sessionRepository.observeSession(), unlockedCredentialRef) { saved, reference ->
        saved?.takeIf { reference != null && it.credentialRef == reference }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val products: StateFlow<List<ProductEntity>> = productRepository.observeProducts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val sealedPacks: StateFlow<Map<String, Int>> = inventoryLedgerDao.observeActive()
        .map { entries -> entries.groupBy { it.productId }.mapValues { (_, rows) -> rows.sumOf { it.sealedPacksDelta } } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val recipes = productRepository.observeRecipes()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val lowStockProducts: StateFlow<List<ProductEntity>> = products
        .combine(MutableStateFlow(Unit)) { values, _ ->
            values.filter { product ->
                if (product.productType == "sellable" || product.deletedAt != null) false
                else if (product.lowStockThreshold > 0) product.unitsInStock <= product.lowStockThreshold
                else when {
                    product.baseUnit == "g" && product.name.contains("powder", true) -> product.unitsInStock <= 1000.0
                    product.name.contains("cone", true) -> product.unitsInStock < 20.0
                    product.name.contains("cup", true) -> product.unitsInStock < 15.0
                    else -> false
                }
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val transactions: StateFlow<List<TransactionEntity>> = checkoutRepository.observeTransactions()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val saleReversals = saleReversalRepository.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val syncState: StateFlow<SyncStateEntity?> = syncRepository.observeSyncState()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    internal fun observeNetIncome(stallId: String, deviceId: String) =
        syncRepository.observeNetIncome(stallId, deviceId)

    val inventorySyncState: StateFlow<SyncStateEntity?> = syncStateDao.observe("catalog-ledger")
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val closingStockCatalog = syncStateDao.observe(CLOSING_COUNTS_CATALOG)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val businessDay: StateFlow<BusinessDayEntity?> = businessDayRepository.observeLatest()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val revenueDeductions = businessDayRepository.observeDeductions()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val searchQuery = MutableStateFlow("")
    private val selectedCategory = MutableStateFlow<String?>(null)
    private val selectedServing = MutableStateFlow<ServingFilter?>(null)
    val serving = selectedServing.asStateFlow()
    private data class CartSelection(val quantity: Int, val addOnQuantity: Int = 0)
    private val cart = MutableStateFlow<Map<String, CartSelection>>(emptyMap())
    @OptIn(ExperimentalCoroutinesApi::class)
    private val catalogStatus = session.flatMapLatest { current ->
        val deviceId = current?.deviceId ?: return@flatMapLatest flowOf(null)
        syncStateDao.observe("catalog-revision:$deviceId").map { it?.status }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val addOnsEnabled = catalogStatus.map { it.supportsAddOns }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val multipleAddOnsEnabled = catalogStatus.map { it == MULTIPLE_ADD_ON_CATALOG_STATUS }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)
    private var checkoutId: UUID? = null
    private val _busy = MutableStateFlow(false)
    private val _syncBusy = MutableStateFlow(false)
    private val _error = MutableStateFlow<String?>(null)
    private val _receipt = MutableStateFlow<CheckoutReceipt?>(null)
    private val _completedReceiptDetails = MutableStateFlow<HistoricalReceipt?>(null)
    private val _syncMessage = MutableStateFlow<String?>(null)
    private val _sessionReady = MutableStateFlow(false)
    private val _amountsVisible = MutableStateFlow(true)

    val isBusy = _busy.asStateFlow()
    val isSyncing = _syncBusy.asStateFlow()
    val error = _error.asStateFlow()
    val receipt = _receipt.asStateFlow()
    val completedReceiptDetails = _completedReceiptDetails.asStateFlow()
    val syncMessage = _syncMessage.asStateFlow()
    val sessionReady = _sessionReady.asStateFlow()
    val amountsVisible = _amountsVisible.asStateFlow()
    val query: StateFlow<String> = searchQuery.asStateFlow()
    val category: StateFlow<String?> = selectedCategory.asStateFlow()

    init {
        viewModelScope.launch {
            var restoredSession: AppSessionEntity? = null
            try {
                restoredSession = sessionRepository.restoreStoredSession(allowExpiredForOfflineWork = true)
                _offlineSignInDetails.value = sessionRepository.offlineSignInDetails()
                _posLocked.value = restoredSession != null && sessionRepository.isLocked()
                if (_posLocked.value) lockedCredentialRef = restoredSession?.credentialRef
                if (_fingerprintEnabled.value && !_fingerprintSignInAvailable.value) {
                    fingerprintAccountId = restoredSession?.userId
                }
                unlockedCredentialRef.value = restoredSession?.credentialRef?.takeUnless { _posLocked.value }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _error.value = error.message ?: "Could not restore this POS. Sign in again."
            } finally {
                _sessionReady.value = true
            }
            if (restoredSession?.isActivated == true && !restoredSession.transferReady && !_posLocked.value) syncToIms()
        }
    }

    val filteredProducts: StateFlow<List<ProductEntity>> = combine(
        products,
        searchQuery,
        selectedCategory,
        selectedServing,
        recipes,
    ) { allProducts, query, category, serving, allRecipes ->
        val productsById = allProducts.associateBy { it.id }
        val recipesByMenu = allRecipes.groupBy { it.parentProductId }
        allProducts.filter { product ->
            product.isSellable && product.productType == "sellable" && product.deletedAt == null &&
                listOfNotNull(product.name, product.menuGroup, product.servingSize, product.flavorName)
                    .joinToString(" ").contains(query.trim(), ignoreCase = true) &&
                (category == null || product.category == category) &&
                (serving == null || serving in menuServings(product, productsById, recipesByMenu[product.id].orEmpty()))
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val categories: StateFlow<List<String>> = products
        .combine(MutableStateFlow(Unit)) { values, _ -> values.filter { it.isSellable && it.productType == "sellable" && it.deletedAt == null }.map { it.category }.distinct().sorted() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private fun cartLinesFor(allProducts: List<ProductEntity>, selections: Map<String, CartSelection>) =
        selections.mapNotNull { (productId, selection) ->
            allProducts.firstOrNull { it.id == productId }?.let { CartLine(it, selection.quantity, selection.addOnQuantity) }
        }

    val cartLines: StateFlow<List<CartLine>> = combine(products, cart, ::cartLinesFor)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val availability: StateFlow<Map<String, MenuAvailability>> = combine(products, recipes, cart) { allProducts, allRecipes, selections ->
        val quantities = selections.mapValues { it.value.quantity }
        allProducts.filter { it.isSellable && it.productType == "sellable" && it.deletedAt == null }
            .associate { it.id to menuAvailability(it, allProducts, allRecipes, quantities) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    fun setQuery(value: String) { searchQuery.value = value }
    fun setCategory(value: String?) {
        selectedServing.value = null
        selectedCategory.value = value
    }

    fun setServing(value: ServingFilter?) {
        selectedCategory.value = null
        selectedServing.value = value
    }

    fun addToCart(product: ProductEntity, addOnQuantity: Int = 0, quantity: Int = 1): Boolean {
        val status = catalogStatus.value
        if (_busy.value || quantity < 1 || addOnQuantity < 0 ||
            (addOnQuantity > 0 && !status.supportsAddOns) ||
            (addOnQuantity > quantity && status != MULTIPLE_ADD_ON_CATALOG_STATUS)
        ) return false
        val latest = products.value.firstOrNull {
            it.id == product.id && it.isSellable && it.productType == "sellable" && it.deletedAt == null
        }
        if (latest == null || latest.priceCents != product.priceCents || latest.receiptName != product.receiptName) {
            _error.value = "This product option changed. Choose it again to see its current details."
            return false
        }
        val current = cart.value[latest.id]
        val available = additionalAvailable(latest)
        val inCart = current?.quantity ?: 0
        if (quantity > available || quantity > Int.MAX_VALUE - inCart) {
            _error.value = if (quantity > 1 || available > 0) {
                "There isn't enough stock to add $quantity of ${latest.receiptName}."
            } else if (hasRecipe(latest)) {
                "Not enough ingredients for ${latest.receiptName}."
            } else {
                "${latest.receiptName} is sold out."
            }
            return false
        }
        val addOnsInCart = current?.addOnQuantity ?: 0
        if (addOnQuantity > Int.MAX_VALUE - addOnsInCart) return false
        val next = CartSelection(inCart + quantity, addOnsInCart + addOnQuantity)
        cart.value = cart.value + (latest.id to next)
        _error.value = null
        return true
    }

    fun hasRecipe(product: ProductEntity): Boolean = recipes.value.any { it.parentProductId == product.id }

    fun additionalAvailable(product: ProductEntity): Int =
        additionalMenuPortions(product, products.value, recipes.value, cart.value.mapValues { it.value.quantity })

    fun removeFromCart(productId: String) {
        if (_busy.value) return
        val current = cart.value[productId] ?: return
        val remaining = current.quantity - 1
        val addOnQuantity = if (catalogStatus.value == MULTIPLE_ADD_ON_CATALOG_STATUS) {
            current.addOnQuantity
        } else {
            current.addOnQuantity.coerceAtMost(remaining)
        }
        cart.value = if (remaining == 0) cart.value - productId
        else cart.value + (productId to CartSelection(remaining, addOnQuantity))
        if (cart.value.isEmpty()) checkoutId = null
    }

    fun setAddOnQuantity(productId: String, quantity: Int) {
        val current = cart.value[productId] ?: return
        if (_busy.value || quantity < 0) return
        val status = catalogStatus.value
        if (quantity > current.addOnQuantity &&
            (!status.supportsAddOns || (quantity > current.quantity && status != MULTIPLE_ADD_ON_CATALOG_STATUS))
        ) return
        cart.value = cart.value + (productId to current.copy(addOnQuantity = quantity))
    }

    fun clearCart() {
        cart.value = emptyMap()
        checkoutId = null
    }

    fun openDay(stallCode: String, employeeId: String, password: String, onSuccess: () -> Unit) {
        runAction(onSuccess) {
            val signedIn = sessionRepository.signIn(stallCode, employeeId, password, requireActivation = true)
            openDayFor(signedIn)
        }
    }

    fun openDayWithFingerprint(cipher: Cipher, onSuccess: () -> Unit) {
        if (!canUseFingerprint()) return
        val generation = backgroundGeneration
        runAction(onSuccess) {
            val signedIn = authenticateFingerprint(cipher)
            check(isCurrentPrompt(generation)) { "Verify your identity again to open the stall." }
            openDayFor(signedIn)
        }
    }

    private suspend fun openDayFor(signedIn: AppSessionEntity) {
        check(signedIn.isActivated) { "Activate the POS before opening the stall." }
        finishSignIn(signedIn)
        businessDayRepository.openDay()
        syncToIms()
    }

    fun closeDay(
        businessDayId: String,
        notes: String,
        collectedCashCents: Long,
        stockCounts: Map<String, ClosingStockCount>,
        onSuccess: () -> Unit = {},
    ) {
        runAction(onSuccess) {
            businessDayRepository.closeDay(notes, collectedCashCents, businessDayId, stockCounts)
        }
    }

    fun recordRevenueDeduction(amountCents: Long, reason: String, affectsProfit: Boolean = true, onSuccess: () -> Unit = {}) {
        runAction(onSuccess) { businessDayRepository.recordDeduction(amountCents, reason, affectsProfit) }
    }

    fun reverseSale(transactionId: String, kind: String, reason: String, restock: Boolean, cashReturnedCents: Long,
                    onSuccess: () -> Unit = {}) {
        runAction(onSuccess) { saleReversalRepository.reverse(transactionId, kind, reason, restock, cashReturnedCents) }
    }

    fun signIn(stallCode: String, employeeId: String, password: String) {
        runAction {
            val signedIn = sessionRepository.signIn(stallCode, employeeId, password)
            finishSignIn(signedIn)
            if (signedIn.isActivated) syncToIms()
        }
    }

    fun reconnectCloud(stallCode: String, employeeId: String, password: String, onSuccess: () -> Unit) {
        runAction(onSuccess) {
            val signedIn = sessionRepository.reconnectCloud(stallCode, employeeId, password)
            finishSignIn(signedIn)
            syncToIms()
        }
    }

    fun signInWithFingerprint(cipher: Cipher) {
        if (!canUseFingerprint()) return
        val generation = backgroundGeneration
        runAction {
            val signedIn = authenticateFingerprint(cipher)
            check(isCurrentPrompt(generation)) { "Verify your identity again to sign in." }
            finishSignIn(signedIn)
            syncToIms()
        }
    }

    private fun canUseFingerprint() = _fingerprintEnabled.value && appInForeground
    private fun isCurrentPrompt(generation: Long) = appInForeground && generation == backgroundGeneration

    private suspend fun authenticateFingerprint(cipher: Cipher): AppSessionEntity {
        val credential = fingerprintLoginStore.readCredential(cipher)
        return try {
            sessionRepository.signInWithFingerprint(credential.userId, credential.secret)
        } catch (error: FingerprintSignInRejectedException) {
            fingerprintAccountId = null
            throw error
        }
    }

    private suspend fun finishSignIn(signedIn: AppSessionEntity) {
        val previousReference = unlockedCredentialRef.value
        val preserveCart = previousReference == signedIn.credentialRef ||
            (_posLocked.value && lockedCredentialRef == signedIn.credentialRef)
        sessionRepository.unlock(signedIn)
        if (_fingerprintEnabled.value && fingerprintAccountId != signedIn.userId) clearFingerprintEnrollment()
        _offerFingerprintSetup.value = !preserveCart &&
            !_fingerprintSignInAvailable.value && !signedIn.userId.isNullOrBlank()
        _offlineSignInDetails.value = sessionRepository.offlineSignInDetails()
        unlockedCredentialRef.value = signedIn.credentialRef
        lockedCredentialRef = null
        _posLocked.value = false
        if (!preserveCart) clearCart()
    }

    fun activate(deviceCode: String, onSuccess: () -> Unit) {
        runAction(onSuccess) {
            sessionRepository.activate(deviceCode)
            _offlineSignInDetails.value = sessionRepository.offlineSignInDetails()
            syncToIms()
        }
    }

    fun prepareReplacement() {
        runAction {
            val stallId = session.value?.stallId ?: error("Sign in before preparing replacement.")
            check(!businessDayRepository.hasOpenDay(stallId)) { "Close the operating day before preparing replacement." }
            val report = syncRepository.sync()
            check(report.permanentFailures == 0 && !syncRepository.hasPendingWork()) {
                "Some POS records have not synced. Resolve them before replacing this device."
            }
            sessionRepository.prepareReplacement()
            _syncMessage.value = "This POS is ready for replacement for 30 minutes. Ask the System Administrator to create the new code in Users & access."
        }
    }

    fun signOut() {
        runAction {
            val serverConfirmed = sessionRepository.signOut()
            dismissFingerprintSetup()
            clearCart()
            searchQuery.value = ""
            selectedCategory.value = null
            selectedServing.value = null
            dismissReceipt()
            if (_fingerprintEnabled.value && !_fingerprintSignInAvailable.value) clearFingerprintEnrollment()
            _posLocked.value = false
            unlockedCredentialRef.value = null
            lockedCredentialRef = null
            if (!serverConfirmed) _error.value = "Signed out on this POS. The server could not confirm sign-out."
        }
    }

    fun dismissFingerprintSetup() { _offerFingerprintSetup.value = false }

    fun prepareFingerprintEnrollment(): Cipher = fingerprintLoginStore.prepareEnableCipher()
    fun prepareFingerprintUnlock(): Cipher = try {
        fingerprintLoginStore.prepareUnlockCipher()
    } catch (error: Exception) {
        // Keep the session locked until password sign-in can reset the setup.
        fingerprintAccountId = null
        throw error
    }

    fun enableFingerprintLogin(cipher: Cipher) {
        runAction {
            val userId = requireNotNull(session.value?.userId) { "Sign in before enabling fingerprint login." }
            fingerprintLoginStore.enable(userId, cipher) { secret ->
                sessionRepository.setFingerprintCredential(userId, secret)
            }
            fingerprintAccountId = userId
            _fingerprintEnabled.value = true
            _fingerprintSignInAvailable.value = true
            dismissFingerprintSetup()
        }
    }

    fun disableFingerprintLogin() {
        runAction {
            val userId = session.value?.userId
            val registered = _fingerprintSignInAvailable.value
            clearFingerprintEnrollment()
            if (registered && userId != null) {
                try {
                    withTimeoutOrNull(5_000) { sessionRepository.setFingerprintCredential(userId, null) }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    // The local credential and its key are already gone.
                }
            }
        }
    }

    private fun clearFingerprintEnrollment() {
        fingerprintLoginStore.disable()
        _fingerprintEnabled.value = false
        _fingerprintSignInAvailable.value = false
        fingerprintAccountId = null
    }

    fun unlockWithFingerprint(cipher: Cipher) {
        if (!_posLocked.value || !appInForeground) return
        val generation = backgroundGeneration
        runAction {
            val restored = sessionRepository.restoreStoredSession(allowExpiredForOfflineWork = true, activateToken = false)
                ?: error("Sign in with your password to unlock this POS.")
            fingerprintLoginStore.verifyAccount(restored.userId, cipher)
            sessionRepository.checkFingerprintUnlock(restored)
            if (!isCurrentPrompt(generation)) return@runAction
            finishSignIn(restored)
            syncToIms()
        }
    }

    fun onAppForegrounded() { appInForeground = true }
    fun onAppBackgrounded() {
        appInForeground = false
        backgroundGeneration++
    }

    fun lockPos() {
        val reference = unlockedCredentialRef.value ?: return
        runAction {
            sessionRepository.lock()
            lockedCredentialRef = reference
            unlockedCredentialRef.value = null
            _posLocked.value = true
        }
    }

    fun checkout(cashReceivedCents: Long, onSuccess: () -> Unit) {
        val quantities = cart.value
        if (quantities.isEmpty()) return
        runAction(onSuccess) {
            val lines = cartLinesFor(products.value, quantities)
            check(lines.size == quantities.size) { "A cart product is no longer available. Update the cart before checkout." }
            val id = checkoutId ?: UUID.randomUUID().also { checkoutId = it }
            _receipt.value = checkoutRepository.checkout(lines, cashReceivedCents, id)
            clearCart()
            // This presentation read must not turn an already committed sale into a failed checkout.
            _completedReceiptDetails.value = runCatching {
                checkoutRepository.getHistoricalReceipt(requireNotNull(_receipt.value).transactionId)
            }.getOrNull()
        }
    }

    fun receiveStock(productId: String, quantity: Double, notes: String, onSuccess: () -> Unit) {
        runAction(onSuccess) { stockReceivingRepository.receive(productId, quantity, notes) }
    }

    fun openPowderPacks(productId: String, packs: Int, onSuccess: () -> Unit) {
        runAction(onSuccess) { powderPackRepository.open(productId, packs) }
    }

    fun dismissError() { _error.value = null }
    fun dismissReceipt() { _receipt.value = null; _completedReceiptDetails.value = null }

    suspend fun loadHistoricalReceipt(transactionId: String): HistoricalReceipt? {
        val stallId = session.value?.takeIf { it.isActivated }?.stallId ?: return null
        return checkoutRepository.getHistoricalReceipt(transactionId)?.takeIf { it.transaction.stallId == stallId }
    }

    fun toggleAmountsVisible() { _amountsVisible.value = !_amountsVisible.value }

    fun syncToIms() {
        if (_syncBusy.value) return
        _syncBusy.value = true
        viewModelScope.launch {
            try {
                _syncMessage.value = null
                val report = syncRepository.sync()
                _syncMessage.value = if (report.permanentFailures == 0) {
                    val uploads = buildList {
                        if (report.pushed > 0) add(if (report.pushed == 1) "1 sale" else "${report.pushed} sales")
                        if (report.businessDaysSynced > 0) add(if (report.businessDaysSynced == 1) "1 operating-day update" else "${report.businessDaysSynced} operating-day updates")
                        if (report.ledgerEntriesSynced > 0) add(if (report.ledgerEntriesSynced == 1) "1 inventory movement" else "${report.ledgerEntriesSynced} inventory movements")
                        if (report.closingsSynced > 0) add(if (report.closingsSynced == 1) "1 daily closing" else "${report.closingsSynced} daily closings")
                        if (report.deductionsSynced > 0) add(if (report.deductionsSynced == 1) "1 deduction" else "${report.deductionsSynced} deductions")
                        if (report.reversalsSynced > 0) add(if (report.reversalsSynced == 1) "1 reversal" else "${report.reversalsSynced} reversals")
                    }
                    "${uploads.joinToString(" and ").ifBlank { "No queued changes" }} uploaded. Catalog and inventory updated."
                } else {
                    "${report.pushed} sales uploaded; ${report.permanentFailures} queued records need attention. ${report.failureMessage.orEmpty()} Catalog and inventory updated."
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _syncMessage.value = error.message ?: "Sync failed. Saved sales remain on this device."
            } finally {
                _syncBusy.value = false
            }
        }
    }

    private fun runAction(onSuccess: () -> Unit = {}, action: suspend () -> Unit) {
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch {
            _error.value = null
            try {
                action()
                onSuccess()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _error.value = error.message ?: "Something went wrong."
            } finally {
                _busy.value = false
            }
        }
    }
}
