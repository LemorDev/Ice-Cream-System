package com.icecreampost.pos.data.remote.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class PosNetIncomeDto(
    @SerialName("stall_id") val stallId: String,
    @SerialName("device_id") val deviceId: String,
    @SerialName("updated_at") val updatedAt: String,
    val days: List<PosNetIncomeDayDto>,
)

@Serializable
data class PosNetIncomeDayDto(
    @SerialName("business_date") val businessDate: String,
    @SerialName("net_income_cents") val netIncomeCents: Long,
)
