package com.icecreampost.pos.ui.navigation

import android.net.Uri

object Routes {
    const val LOGIN = "login"
    const val ACTIVATION = "activation"
    const val HOME = "home"
    const val CATALOG = "catalog"
    const val CART = "cart"
    const val PAYMENT = "payment"
    const val RECEIPT = "receipt"
    const val INVENTORY = "inventory"
    const val HISTORY = "history"
    const val SETTINGS = "settings"
    const val MORE = "more"
    const val OPERATING_DAY = "operating-day"
    const val DEDUCTIONS = "deductions"
    const val SYNC = "sync-status"
    const val DEVICE = "device-information"
    const val UPDATES = "app-updates"
    const val TRANSACTION_ID = "transactionId"
    private const val HISTORY_RECEIPT_BASE = "history-receipt"
    const val HISTORY_RECEIPT = "$HISTORY_RECEIPT_BASE/{$TRANSACTION_ID}"

    fun historyReceipt(transactionId: String): String = "$HISTORY_RECEIPT_BASE/${Uri.encode(transactionId)}"
}
