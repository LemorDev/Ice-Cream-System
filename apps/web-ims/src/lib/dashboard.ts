import type { DailyProfitReport, DailyStoreClosing, InventoryEntry, OverheadItem, Product, RevenueDeduction, SaleComponent, Transaction, TransactionItem } from './types'
import { getSalesReportRange } from './reporting-period.ts'

export const DEFAULT_OVERHEAD_ITEMS: OverheadItem[] = [
  { key: 'cashier', label: 'Cashier pay', dailyRate: 500.0, icon: 'cashier', description: 'Daily cashier wage' },
  { key: 'rent', label: 'Stall rent', dailyRate: 200.0, icon: 'rent', description: 'Daily space/booth rental' },
  { key: 'electricity', label: 'Electricity', dailyRate: 33.33, icon: 'electricity', description: 'Power for freezers & lighting' },
  { key: 'water', label: 'Water', dailyRate: 10.0, icon: 'water', description: 'Sanitation & cleaning water' },
]

export const FIXED_OVERHEAD_ITEMS = DEFAULT_OVERHEAD_ITEMS

function moneyCents(amount: number): number {
  const cents = Math.abs(amount) * 100
  const rounded = Math.round(cents + cents * Number.EPSILON)
  return amount < 0 && rounded > 0 ? -rounded : rounded
}

export function calculateDailyOverhead(items: OverheadItem[] = DEFAULT_OVERHEAD_ITEMS): number {
  return moneyCents(items.reduce((sum, item) => sum + (Number(item.dailyRate) || 0), 0)) / 100
}

export const DAILY_FIXED_OVERHEAD = calculateDailyOverhead(DEFAULT_OVERHEAD_ITEMS) // 743.33

export function transactionBusinessDate(transaction: Transaction): string {
  return transaction.business_date ?? getBusinessDateKey(transaction.occurred_at)
}

export function getBusinessDateKey(value: string | Date = new Date()): string {
  const date = typeof value === 'string' ? new Date(value) : value
  const parts = new Intl.DateTimeFormat('en-US', {
    timeZone: 'Asia/Manila', year: 'numeric', month: '2-digit', day: '2-digit',
  }).formatToParts(date)
  const part = (type: Intl.DateTimeFormatPartTypes) => parts.find((item) => item.type === type)?.value ?? ''
  return `${part('year')}-${part('month')}-${part('day')}`
}

export function shiftDateKey(date: string, days: number): string {
  const value = new Date(`${date}T00:00:00Z`)
  value.setUTCDate(value.getUTCDate() + days)
  return value.toISOString().slice(0, 10)
}

export function formatDateRangeLabel(from: string, to: string): string {
  const dateKeyPattern = /^\d{4}-\d{2}-\d{2}$/
  if (!dateKeyPattern.test(from) || !dateKeyPattern.test(to) || from > to) return 'Selected period'
  const format = new Intl.DateTimeFormat('en-PH', { month: 'short', day: 'numeric', year: 'numeric', timeZone: 'UTC' })
  const start = format.format(new Date(`${from}T00:00:00Z`))
  const end = format.format(new Date(`${to}T00:00:00Z`))
  return from === to ? start : `${start} – ${end}`
}

export function getRevenueTrend(transactions: Transaction[], from: string, to: string, granularity: 'day' | 'month' = 'day') {
  if (!getSalesReportRange({ period: 'custom', from, to })) return []

  const bucketDate = (date: string) => granularity === 'month' ? `${date.slice(0, 7)}-01` : date
  const totals = new Map<string, { revenueCents: number; orders: number }>()
  for (const transaction of transactions) {
    if (transaction.status !== 'completed') continue
    const date = transactionBusinessDate(transaction)
    if (date < from || date > to) continue
    const bucket = bucketDate(date)
    const current = totals.get(bucket) ?? { revenueCents: 0, orders: 0 }
    current.revenueCents += moneyCents(transaction.total_amount)
    current.orders += 1
    totals.set(bucket, current)
  }

  const points = []
  const cursor = new Date(`${bucketDate(from)}T00:00:00Z`)
  const end = new Date(`${bucketDate(to)}T00:00:00Z`)
  while (cursor <= end) {
    const date = cursor.toISOString().slice(0, 10)
    const bucket = totals.get(date)
    points.push({ date, revenue: (bucket?.revenueCents ?? 0) / 100, orders: bucket?.orders ?? 0 })
    if (granularity === 'month') cursor.setUTCMonth(cursor.getUTCMonth() + 1)
    else cursor.setUTCDate(cursor.getUTCDate() + 1)
  }
  return points
}

export function getProductPerformance(
  transactions: Transaction[], transactionItems: TransactionItem[], from: string, to: string,
  catalog: Product[] = [],
) {
  if (!getSalesReportRange({ period: 'custom', from, to })) return []

  const completed = new Set(
    transactions
      .filter((transaction) => transaction.status === 'completed')
      .filter((transaction) => {
        const date = transactionBusinessDate(transaction)
        return date >= from && date <= to
      })
      .map((transaction) => transaction.id),
  )
  const catalogNames = new Map(catalog.map((product) => [product.id, product.name]))
  const products = new Map<string, { name: string; unitsSold: number; revenueCents: number; orderIds: Set<string> }>()
  for (const item of transactionItems) {
    if (!completed.has(item.transaction_id)) continue
    const key = item.product_id ?? item.product_name
    const name = item.catalog_product_name ?? catalogNames.get(key) ?? item.product_name
    const current = products.get(key) ?? { name, unitsSold: 0, revenueCents: 0, orderIds: new Set<string>() }
    current.unitsSold += item.quantity
    current.revenueCents += moneyCents(item.line_total)
    current.orderIds.add(item.transaction_id)
    products.set(key, current)
  }
  return [...products]
    .map(([id, product]) => ({
      id,
      name: product.name,
      unitsSold: product.unitsSold,
      revenue: product.revenueCents / 100,
      orders: product.orderIds.size,
    }))
    .sort((a, b) => b.revenue - a.revenue || b.unitsSold - a.unitsSold)
}

export function getDashboardMetrics(products: Product[], inventory: InventoryEntry[], transactions: Transaction[], today: string) {
  const stock = inventory.reduce<Record<string, number>>((result, entry) => {
    result[entry.product_id] = (result[entry.product_id] ?? 0) + entry.quantity_delta
    return result
  }, {})
  const todayTransactions = transactions.filter((transaction) => transactionBusinessDate(transaction) === today)
  const completedSales = todayTransactions.filter((transaction) => transaction.status === 'completed')
  return {
    sales: completedSales.reduce((sum, transaction) => sum + transaction.total_amount, 0),
    completedSales: completedSales.length,
    lowStock: products.filter((product) => (stock[product.id] ?? 0) <= product.low_stock_threshold).map((product) => product.id),
    activeProducts: products.filter((product) => product.is_sellable).length,
    stock,
  }
}

/** Build a cost-price lookup from the product list keyed by product id. */
function buildCostMap(products: Product[]): Record<string, number> {
  return products.reduce<Record<string, number>>((map, product) => {
    map[product.id] = product.cost_price
    return map
  }, {})
}

/** Ledger deltas use base units; purchase costs are stored per pack. */
function buildBaseUnitCostMap(products: Product[]): Record<string, number> {
  return products.reduce<Record<string, number>>((map, product) => {
    const unitsPerPack = Number(product.pack_size) * Number(product.conversion_rate)
    map[product.id] = product.cost_price / (Number.isFinite(unitsPerPack) && unitsPerPack > 0 ? unitsPerPack : 1)
    return map
  }, {})
}

/**
 * Compute a daily profit report for a given date range.
 *
 * - Revenue  = sum of `total_amount` on completed transactions
 * - COGS     = saved sale-time cost for completed sales; legacy rows fall back to current catalog cost
 * - Waste    = cost of items in void_waste inventory entries + adjustment removals
 * - Overhead = booked closing overhead or configured daily expenses for operating days
 * - Profit   = Revenue − COGS − Waste − Overhead − POS deductions marked as additional expenses
 */
export function getDailyProfitReport(
  products: Product[],
  inventory: InventoryEntry[],
  transactions: Transaction[],
  transactionItems: TransactionItem[],
  from: string,
  to: string,
  overheadItems: OverheadItem[] = DEFAULT_OVERHEAD_ITEMS,
  operatingDates: string[] = [],
  reportResetAt: string | null = null,
  deductions: RevenueDeduction[] = [],
  closings: DailyStoreClosing[] = [],
  saleComponents: SaleComponent[] = [],
): DailyProfitReport[] {
  const costMap = buildCostMap(products)
  const baseUnitCostMap = buildBaseUnitCostMap(products)
  const dailyOverhead = calculateDailyOverhead(overheadItems)
  const resetTime = reportResetAt ? Date.parse(reportResetAt) : NaN

  // Use the opening date for overnight activity and include closing-only dates.
  const inPeriod = (date: string) => date >= from && date <= to
  const openings = new Set(operatingDates.filter(inPeriod))
  const closingsByDate = new Map(closings.filter((closing) => inPeriod(closing.business_date))
    .map((closing) => [closing.business_date, closing]))
  for (const date of closingsByDate.keys()) openings.add(date)

  const txByDate = new Map<string, Transaction[]>()
  const unbookedSaleDates = new Map<string, string>()
  for (const tx of transactions) {
    const date = transactionBusinessDate(tx)
    if (!inPeriod(date)) continue
    openings.add(date)
    const list = txByDate.get(date) ?? []
    list.push(tx)
    txByDate.set(date, list)
    if (tx.status === 'completed' && tx.cogs === undefined) unbookedSaleDates.set(tx.id, date)
  }

  const unbookedCostByDate = new Map<string, number>()
  for (const item of transactionItems) {
    const date = unbookedSaleDates.get(item.transaction_id)
    if (!date || !item.product_id) continue
    const cost = (costMap[item.product_id] ?? 0) * item.quantity
    unbookedCostByDate.set(date, (unbookedCostByDate.get(date) ?? 0) + cost)
  }

  const wasteByDate = new Map<string, InventoryEntry[]>()
  const powderCentsByDate = new Map<string, number>()
  for (const entry of inventory) {
    if (Number.isFinite(resetTime) && Date.parse(entry.occurred_at) <= resetTime) continue
    if (entry.movement_type === 'pack_unsealed' && entry.quantity_delta < 0) {
      const date = entry.business_date ?? getBusinessDateKey(entry.occurred_at)
      if (inPeriod(date)) {
        const cost = moneyCents(-entry.quantity_delta * (entry.unit_cost ?? 0))
        openings.add(date)
        powderCentsByDate.set(date, (powderCentsByDate.get(date) ?? 0) + cost)
      }
      continue
    }
    if (entry.movement_type !== 'void_waste' && entry.movement_type !== 'adjustment') continue
    // Resetting balances is an inventory correction, not physical waste.
    if (entry.movement_type === 'adjustment' && entry.reason === 'System administrator stock reset') continue
    // For adjustments, only count negative (removal) entries as waste
    if (entry.movement_type === 'adjustment' && entry.quantity_delta >= 0) continue
    const date = entry.business_date ?? getBusinessDateKey(entry.occurred_at)
    if (!inPeriod(date)) continue
    if (entry.business_day_id) openings.add(date)
    const list = wasteByDate.get(date) ?? []
    list.push(entry)
    wasteByDate.set(date, list)
  }

  const deductionsByDate = new Map<string, RevenueDeduction[]>()
  for (const entry of deductions) {
    if (!inPeriod(entry.business_date)) continue
    if (Number.isFinite(resetTime) && !(Date.parse(entry.occurred_at) > resetTime)) continue
    openings.add(entry.business_date)
    const list = deductionsByDate.get(entry.business_date) ?? []
    list.push(entry)
    deductionsByDate.set(entry.business_date, list)
  }

  const dates = [...new Set([...openings, ...wasteByDate.keys()])].sort()

  return dates.map((date) => {
    const dayTx = txByDate.get(date) ?? []
    const completed = dayTx.filter((tx) => tx.status === 'completed')
    const voided = dayTx.filter((tx) => tx.status === 'voided')
    const revenueCents = completed.reduce((sum, tx) => sum + moneyCents(tx.total_amount), 0)

    const saleCost = completed.reduce((sum, tx) => sum + (tx.cogs ?? 0), unbookedCostByDate.get(date) ?? 0)
    const cogsCents = moneyCents(saleCost) + (powderCentsByDate.get(date) ?? 0)

    // Waste cost: cost of wasted items (void_waste entries + negative adjustments)
    const wasteEntries = wasteByDate.get(date) ?? []
    const countedWasteProducts = new Set<string>()
    let wasteCost = 0
    for (const entry of wasteEntries) {
      const unitCost = costMap[entry.product_id] ?? 0
      if (entry.movement_type === 'void_waste') {
        const wasteKey = entry.reference_id ? `${entry.reference_id}:${entry.product_id}` : entry.id
        if (countedWasteProducts.has(wasteKey)) continue
        countedWasteProducts.add(wasteKey)
        const snapshot = saleComponents.find((component) => component.transaction_id === entry.reference_id &&
          component.product_id === entry.product_id)
        if (snapshot) {
          wasteCost += snapshot.cost_total
          continue
        }
        // A reversal creates one zero-delta marker per sale item. Match the
        // transaction and product, counting repeated product lines only once.
        const refItems = transactionItems.filter(
          (item) => item.transaction_id === entry.reference_id && item.product_id === entry.product_id,
        )
        if (refItems.length > 0) {
          for (const item of refItems) {
            wasteCost += unitCost * item.quantity
          }
        } else {
          // Older/imported waste rows may carry a quantity. Zero-delta markers
          // without their sale items do not tell us how many units were wasted.
          wasteCost += Math.abs(entry.quantity_delta) * unitCost
        }
      } else {
        // Adjustment deltas are in base units, not purchased packs.
        wasteCost += Math.abs(entry.quantity_delta) * (entry.unit_cost ?? baseUnitCostMap[entry.product_id] ?? 0)
      }
    }

    const closing = closingsByDate.get(date)
    const fixedOverhead = closing?.overhead_cost ?? (openings.has(date) ? dailyOverhead : 0)
    const wasteCents = moneyCents(wasteCost)
    const overheadCents = moneyCents(fixedOverhead)
    const recordedDeductions = deductionsByDate.get(date) ?? []
    const { cashCents, expenseCents } = getDeductionTotals(recordedDeductions, closing)
    const netProfitCents = revenueCents - cogsCents - wasteCents - overheadCents - expenseCents

    return {
      businessDate: date,
      revenue: revenueCents / 100,
      cogs: cogsCents / 100,
      wasteCost: wasteCents / 100,
      fixedOverhead: overheadCents / 100,
      overheadRecorded: closing?.overhead_cost != null,
      overheadConfigured: closing?.overhead_cost == null && openings.has(date),
      revenueDeduction: cashCents / 100,
      profitDeduction: expenseCents / 100,
      deductionEntries: recordedDeductions,
      netProfit: netProfitCents / 100,
      completedSales: completed.length,
      voidedSales: voided.length,
    }
  })
}

function getDeductionTotals(entries: RevenueDeduction[], closing: DailyStoreClosing | undefined) {
  let cashCents = 0
  let expenseCents = 0
  let itemizedClosingCash = 0
  let itemizedClosingExpense = 0
  for (const entry of entries) {
    const amount = moneyCents(entry.amount)
    cashCents += amount
    if (entry.affects_profit) expenseCents += amount
    if (closing && (!closing.business_day_id || entry.business_day_id === closing.business_day_id)) {
      itemizedClosingCash += amount
      if (entry.affects_profit) itemizedClosingExpense += amount
    }
  }

  if (closing) {
    const savedCash = moneyCents(closing.revenue_deduction ?? 0)
    const unitemizedCash = Math.max(0, savedCash - itemizedClosingCash)
    if (unitemizedCash > 0) {
      const inferredExpense = moneyCents(closing.gross_sales - closing.cogs - closing.waste_cost -
        closing.overhead_cost - closing.net_profit)
      // The oldest closings recorded every embedded deduction as an expense.
      const savedExpense = inferredExpense >= 0 && inferredExpense <= savedCash ? inferredExpense : savedCash
      cashCents += unitemizedCash
      expenseCents += Math.min(unitemizedCash, Math.max(0, savedExpense - itemizedClosingExpense))
    }
  }
  return { cashCents, expenseCents }
}

export function getNetIncomeBreakdown(days: DailyProfitReport[], overheadItems: OverheadItem[]) {
  const totals = {
    revenue: 0, cogs: 0, wasteCost: 0, overhead: 0, profitDeductions: 0, cashOnlyDeductions: 0, netIncome: 0,
  }
  const recordedOverhead = { days: 0, total: 0 }
  let configuredDays = 0
  let unitemizedDeductions = 0
  let unitemizedCashOnlyDeductions = 0
  const deductionsByReason = new Map<string, { expense: number; cashOnly: number }>()

  for (const day of days) {
    totals.revenue += day.revenue
    totals.cogs += day.cogs
    totals.wasteCost += day.wasteCost
    totals.overhead += day.fixedOverhead
    totals.profitDeductions += day.profitDeduction
    const cashOnly = day.revenueDeduction - day.profitDeduction
    totals.cashOnlyDeductions += cashOnly
    totals.netIncome += day.netProfit

    if (day.overheadRecorded) {
      recordedOverhead.days++
      recordedOverhead.total += day.fixedOverhead
    } else if (day.overheadConfigured) {
      configuredDays++
    }

    unitemizedDeductions += day.profitDeduction
    unitemizedCashOnlyDeductions += cashOnly
    for (const entry of day.deductionEntries) {
      const reason = entry.reason || 'Unspecified reason'
      const group = deductionsByReason.get(reason) ?? { expense: 0, cashOnly: 0 }
      if (entry.affects_profit) {
        group.expense += entry.amount
        unitemizedDeductions -= entry.amount
      } else {
        group.cashOnly += entry.amount
        unitemizedCashOnlyDeductions -= entry.amount
      }
      deductionsByReason.set(reason, group)
    }
  }

  return {
    totals: {
      revenue: moneyCents(totals.revenue) / 100,
      cogs: moneyCents(totals.cogs) / 100,
      wasteCost: moneyCents(totals.wasteCost) / 100,
      overhead: moneyCents(totals.overhead) / 100,
      profitDeductions: moneyCents(totals.profitDeductions) / 100,
      cashOnlyDeductions: moneyCents(totals.cashOnlyDeductions) / 100,
      netIncome: moneyCents(totals.netIncome) / 100,
    },
    recordedOverhead: { ...recordedOverhead, total: moneyCents(recordedOverhead.total) / 100 },
    configuredDays,
    configuredOverhead: configuredDays > 0 ? overheadItems.map((item) => {
      const dailyRate = Number(item.dailyRate) || 0
      return { key: item.key, label: item.label, dailyRate, total: dailyRate * configuredDays }
    }) : [],
    deductions: [...deductionsByReason].sort(([a], [b]) => a.localeCompare(b))
      .map(([reason, amounts]) => ({ reason, ...amounts })),
    unitemizedDeductions: moneyCents(unitemizedDeductions) / 100,
    unitemizedCashOnlyDeductions: moneyCents(unitemizedCashOnlyDeductions) / 100,
  }
}
