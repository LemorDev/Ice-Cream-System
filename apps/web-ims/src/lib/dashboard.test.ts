import assert from 'node:assert/strict'
import test from 'node:test'
import { formatDateRangeLabel, getBusinessDateKey, getDailyProfitReport, getDashboardMetrics, getNetIncomeBreakdown, getProductPerformance, getRevenueTrend } from './dashboard.ts'
import type { DailyStoreClosing, InventoryEntry, Product, RevenueDeduction, Transaction, TransactionItem } from './types'

const products = [
  { id: 'vanilla', is_sellable: true, low_stock_threshold: 2 },
  { id: 'cone', is_sellable: false, low_stock_threshold: 0 },
] as Product[]

const inventory = [
  { product_id: 'vanilla', quantity_delta: 5 },
  { product_id: 'vanilla', quantity_delta: -4 },
  { product_id: 'cone', quantity_delta: 10 },
] as InventoryEntry[]

const transactions = [
  { id: 'sale-1', status: 'completed', total_amount: 40, occurred_at: '2026-08-04T10:00:00Z' },
  { id: 'void-1', status: 'voided', total_amount: 20, occurred_at: '2026-08-04T11:00:00Z' },
  { id: 'old-1', status: 'completed', total_amount: 99, occurred_at: '2026-08-03T11:00:00Z' },
] as Transaction[]

test('dashboard sales only count completed transactions for the selected day', () => {
  const result = getDashboardMetrics(products, inventory, transactions, '2026-08-04')
  assert.equal(result.sales, 40)
  assert.equal(result.completedSales, 1)
})

test('dashboard stock sums ledger movements and flags threshold breaches', () => {
  const result = getDashboardMetrics(products, inventory, transactions, '2026-08-04')
  assert.equal(result.stock.vanilla, 1)
  assert.deepEqual(result.lowStock, ['vanilla'])
  assert.equal(result.activeProducts, 1)
})

test('opening a powder pack reduces available stock and can trigger the purchasing threshold', () => {
  const powder = [{ id: 'powder', is_sellable: false, low_stock_threshold: 2000, tracks_powder_packs: true }] as Product[]
  const movements = [
    { product_id: 'powder', quantity_delta: 3000, sealed_packs_delta: 3, movement_type: 'receive' },
    { product_id: 'powder', quantity_delta: -1000, sealed_packs_delta: -1, movement_type: 'pack_unsealed' },
  ] as InventoryEntry[]
  const before = getDashboardMetrics(powder, movements.slice(0, 1), [], '2026-08-04')
  assert.equal(before.stock.powder, 3000)
  assert.deepEqual(before.lowStock, [])
  const after = getDashboardMetrics(powder, movements, [], '2026-08-04')
  assert.equal(after.stock.powder, 2000)
  assert.deepEqual(after.lowStock, ['powder'])
})

test('an opening books powder cost once to its operating day', () => {
  const movements = [
    { product_id: 'powder', movement_type: 'pack_unsealed', quantity_delta: -1000, unit_cost: 0.185,
      business_date: '2026-08-04', occurred_at: '2026-08-04T17:00:00Z' },
    { product_id: 'powder', movement_type: 'pack_unsealed', quantity_delta: 0, unit_cost: 0.185,
      business_date: '2026-08-04', occurred_at: '2026-08-04T17:01:00Z' },
  ] as InventoryEntry[]
  const [day] = getDailyProfitReport([], movements, [], [], '2026-08-04', '2026-08-04', [])
  assert.equal(day.cogs, 185)
  assert.equal(day.wasteCost, 0)
})

test('business reporting uses the Manila calendar date', () => {
  assert.equal(getBusinessDateKey('2026-08-04T23:30:00Z'), '2026-08-05')
})

test('an overnight sale keeps its opening day and booked cost after a catalog edit', () => {
  const overnight = [{
    id: 'overnight', status: 'completed', total_amount: 50,
    occurred_at: '2026-08-04T16:05:00Z', business_date: '2026-08-04', cogs: 40,
  }] as Transaction[]
  const changedCost = [{ id: 'serve', cost_price: 999 }] as Product[]
  const used = [{ transaction_id: 'overnight', product_id: 'serve', product_name: 'Serve', quantity: 1, line_total: 50 }] as TransactionItem[]
  const waste = [{
    id: 'waste', product_id: 'powder', movement_type: 'adjustment', quantity_delta: -10,
    occurred_at: '2026-08-04T16:10:00Z', business_date: '2026-08-04', unit_cost: 0.5,
  }] as InventoryEntry[]

  const [report] = getDailyProfitReport(changedCost, waste, overnight, used, '2026-08-04', '2026-08-05', [])

  assert.equal(report.businessDate, '2026-08-04')
  assert.equal(report.revenue, 50)
  assert.equal(report.cogs, 40)
  assert.equal(report.wasteCost, 5)
  assert.equal(report.netProfit, 5)
  assert.deepEqual(getRevenueTrend(overnight, '2026-08-04', '2026-08-05').map((point) => point.revenue), [50, 0])
  assert.equal(getProductPerformance(overnight, used, '2026-08-04', '2026-08-04')[0].revenue, 50)
})

test('revenue trend includes zero-sales days and completed transactions only', () => {
  const result = getRevenueTrend(transactions, '2026-08-03', '2026-08-05')
  assert.deepEqual(result, [
    { date: '2026-08-03', revenue: 99, orders: 1 },
    { date: '2026-08-04', revenue: 40, orders: 1 },
    { date: '2026-08-05', revenue: 0, orders: 0 },
  ])
})

test('report date label follows the selected range', () => {
  assert.equal(formatDateRangeLabel('2026-09-01', '2026-09-10'), 'Sep 1, 2026 – Sep 10, 2026')
  assert.equal(formatDateRangeLabel('2026-09-10', '2026-09-10'), 'Sep 10, 2026')
  assert.equal(formatDateRangeLabel('', '2026-09-10'), 'Selected period')
})

test('product performance ranks completed-sale revenue and excludes voided sales', () => {
  const items = [
    { transaction_id: 'sale-1', product_id: 'vanilla', product_name: 'Vanilla', quantity: 2, line_total: 80 },
    { transaction_id: 'sale-1', product_id: 'cone', product_name: 'Cone', quantity: 1, line_total: 20 },
    { transaction_id: 'void-1', product_id: 'vanilla', product_name: 'Vanilla', quantity: 4, line_total: 160 },
  ] as TransactionItem[]
  assert.deepEqual(getProductPerformance(transactions, items, '2026-08-04', '2026-08-04'), [
    { id: 'vanilla', name: 'Vanilla', unitsSold: 2, revenue: 80, orders: 1 },
    { id: 'cone', name: 'Cone', unitsSold: 1, revenue: 20, orders: 1 },
  ])
})

test('product performance counts added prices without changing serving counts or archived names', () => {
  const date = '2026-08-04'
  const sales = [{ id: 'with-extras', status: 'completed', total_amount: 35, business_date: date },
    { id: 'normal', status: 'completed', total_amount: 50, business_date: date },
    { id: 'refunded', status: 'refunded', total_amount: 25, business_date: date }] as Transaction[]
  const items = [
    { transaction_id: 'with-extras', product_id: 'cone', product_name: 'Ube cone + 2 Add-ons', catalog_product_name: 'Ube cone', quantity: 1, line_total: 35 },
    { transaction_id: 'normal', product_id: 'cone', product_name: 'Ube cone', catalog_product_name: 'Ube cone', quantity: 2, line_total: 50 },
    { transaction_id: 'refunded', product_id: 'cone', product_name: 'Ube cone', quantity: 1, line_total: 25 },
  ] as TransactionItem[]
  assert.deepEqual(getProductPerformance(sales, items, date, date), [
    { id: 'cone', name: 'Ube cone', unitsSold: 3, revenue: 85, orders: 2 },
  ])
  assert.deepEqual(getRevenueTrend(sales, date, date), [{ date, revenue: 85, orders: 2 }])
})

test('fixed overhead breakdown sums to 743.33 exactly', async () => {
  const { FIXED_OVERHEAD_ITEMS, DAILY_FIXED_OVERHEAD } = await import('./dashboard.ts')
  assert.equal(FIXED_OVERHEAD_ITEMS.length, 4)
  const sum = FIXED_OVERHEAD_ITEMS.reduce((acc, item) => acc + item.dailyRate, 0)
  assert.equal(Number(sum.toFixed(2)), 743.33)
  assert.equal(Number(DAILY_FIXED_OVERHEAD.toFixed(2)), 743.33)
})

const costProducts = [
  { id: 'vanilla', cost_price: 10 },
  { id: 'cone', cost_price: 2 },
] as Product[]

function wasteMarker(id: string, productId: string): InventoryEntry {
  return {
    id,
    product_id: productId,
    quantity_delta: 0,
    movement_type: 'void_waste',
    reason: 'Quality issue',
    reference_id: 'void-1',
    occurred_at: '2026-08-04T11:00:00Z',
  }
}

test('waste uses the referenced sale quantity instead of assuming one unit', () => {
  const items = [
    { transaction_id: 'void-1', product_id: 'vanilla', quantity: 5 },
    { transaction_id: 'sale-1', product_id: 'vanilla', quantity: 2 },
  ] as TransactionItem[]
  const [report] = getDailyProfitReport(
    costProducts, [wasteMarker('waste-1', 'vanilla')], transactions, items,
    '2026-08-04', '2026-08-04', [],
  )

  assert.equal(report.wasteCost, 50)
  assert.equal(report.cogs, 20)
  assert.equal(report.netProfit, -30)
})

test('recipe ingredient waste uses the original component cost after catalog edits', () => {
  const marker = { ...wasteMarker('waste-powder', 'powder'), business_date: '2026-08-04',
    occurred_at: '2026-08-05T02:05:00Z' }
  const [report] = getDailyProfitReport(
    costProducts, [marker], transactions, [], '2026-08-04', '2026-08-04', [], [], null, [], [],
    [{ id: 'component-1', transaction_id: 'void-1', product_id: 'powder', quantity: 80, cost_total: 40 }],
  )

  assert.equal(report.wasteCost, 40)
})

test('waste counts each product quantity once across multi-product and repeated product lines', () => {
  const items = [
    { transaction_id: 'void-1', product_id: 'vanilla', quantity: 3 },
    { transaction_id: 'void-1', product_id: 'vanilla', quantity: 2 },
    { transaction_id: 'void-1', product_id: 'cone', quantity: 5 },
  ] as TransactionItem[]
  const markers = [
    wasteMarker('waste-1', 'vanilla'),
    wasteMarker('waste-2', 'vanilla'),
    wasteMarker('waste-3', 'cone'),
  ]
  const [report] = getDailyProfitReport(
    costProducts, markers, transactions, items, '2026-08-04', '2026-08-04', [],
  )

  assert.equal(report.wasteCost, 60)
  assert.equal(report.cogs, 0)
})

test('stock adjustments count removals as waste and exclude restocked products', () => {
  const inventory = [
    { ...wasteMarker('remove-1', 'vanilla'), movement_type: 'adjustment', quantity_delta: -3 },
    { ...wasteMarker('add-1', 'vanilla'), movement_type: 'adjustment', quantity_delta: 5 },
    { ...wasteMarker('restock-1', 'cone'), movement_type: 'void_restock', quantity_delta: 5 },
  ] as InventoryEntry[]
  const [report] = getDailyProfitReport(
    costProducts, inventory, transactions, [], '2026-08-04', '2026-08-04', [],
  )

  assert.equal(report.wasteCost, 30)
})

test('financial reset excludes old adjustments without removing later waste on the same day', () => {
  const entries = [
    { ...wasteMarker('old', 'vanilla'), movement_type: 'adjustment', quantity_delta: -450_000, occurred_at: '2026-08-04T10:00:00Z' },
    { ...wasteMarker('new', 'vanilla'), movement_type: 'adjustment', quantity_delta: -3, occurred_at: '2026-08-04T12:00:00Z' },
  ] as InventoryEntry[]
  const [report] = getDailyProfitReport(
    costProducts, entries, [], [], '2026-08-04', '2026-08-04', [], [], '2026-08-04T11:00:00Z',
  )

  assert.equal(report.wasteCost, 30)
  assert.equal(report.netProfit, -30)
})

test('reset inventory corrections do not appear as waste or create report days', () => {
  const entries = [
    { ...wasteMarker('reset', 'vanilla'), movement_type: 'adjustment', quantity_delta: -100, reason: 'System administrator stock reset' },
  ] as InventoryEntry[]
  assert.deepEqual(getDailyProfitReport(costProducts, entries, [], [], '2026-08-04', '2026-08-04', []), [])
})

test('off-day waste reduces income without adding a day of expenses, using daily cent rounding', () => {
  const from = '2026-08-04'
  const to = '2026-08-05'
  const overhead = [{ key: 'rent', label: 'Rent', dailyRate: 20 }]
  const movements = [from, to].map((date) => ({
    ...wasteMarker(date, 'component'), business_date: date, movement_type: 'adjustment',
    unit_cost: 1.005, quantity_delta: -1,
  })) as InventoryEntry[]
  const days = getDailyProfitReport([], movements, [], [], from, to, overhead, [to])
  assert.deepEqual(days.map((day) => [day.wasteCost, day.fixedOverhead, day.netProfit]), [
    [1.01, 0, -1.01], [1.01, 20, -21.01],
  ])
  const breakdown = getNetIncomeBreakdown(days, overhead)
  assert.equal(breakdown.totals.wasteCost, 2.02)
  assert.equal(breakdown.totals.netIncome, -22.02)
  assert.equal(breakdown.configuredDays, 1)
})

test('adjustment removal uses purchase cost per base unit, not per pack', () => {
  const powder = [{ id: 'powder', cost_price: 185, pack_size: 1000, conversion_rate: 1 }] as Product[]
  const entries = [{ ...wasteMarker('remove', 'powder'), movement_type: 'adjustment', quantity_delta: -10_000 }] as InventoryEntry[]
  const [report] = getDailyProfitReport(powder, entries, [], [], '2026-08-04', '2026-08-04', [])
  assert.equal(report.wasteCost, 1850)
})

test('profit report includes an opened business day even when it has no sales', () => {
  const [report] = getDailyProfitReport(
    costProducts, [], [], [], '2026-08-05', '2026-08-05', [{ key: 'rent', label: 'Rent', dailyRate: 200 }], ['2026-08-05'],
  )

  assert.equal(report.businessDate, '2026-08-05')
  assert.equal(report.revenue, 0)
  assert.equal(report.fixedOverhead, 200)
  assert.equal(report.netProfit, -200)
})

test('POS cash deductions reduce expected profit once and remain separate from fixed overhead', () => {
  const [report] = getDailyProfitReport(
    costProducts, [], [], [], '2026-08-05', '2026-08-05',
    [{ key: 'rent', label: 'Rent', dailyRate: 200 }], ['2026-08-05'], null,
    [{ id: 'deduction-1', amount: 50, affects_profit: true, business_date: '2026-08-05', occurred_at: '2026-08-05T04:00:00Z' }] as never,
    [{ business_date: '2026-08-05', revenue_deduction: 50 }] as never,
  )
  assert.equal(report.fixedOverhead, 200)
  assert.equal(report.revenueDeduction, 50)
  assert.equal(report.profitDeduction, 50)
  assert.equal(report.netProfit, -250)
})

test('cash taken to pay existing overhead reduces cash but not profit twice', () => {
  const [report] = getDailyProfitReport(
    costProducts, [], [], [], '2026-08-05', '2026-08-05',
    [{ key: 'rent', label: 'Rent', dailyRate: 200 }], ['2026-08-05'], null,
    [{ id: 'deduction-1', amount: 50, affects_profit: false, business_date: '2026-08-05', occurred_at: '2026-08-05T04:00:00Z' }] as never,
  )
  assert.equal(report.revenueDeduction, 50)
  assert.equal(report.profitDeduction, 0)
  assert.equal(report.netProfit, -200)
})

test('the report keeps deduction-only days and distinguishes embedded expenses from cash transfers', () => {
  const date = '2026-08-04'
  const next = '2026-08-05'
  const later = '2026-08-06'
  const deductions = [
    { id: 'other-shift', business_day_id: 'old-shift', business_date: date, reason: 'Supplies', amount: 5, affects_profit: true },
    { id: 'known', business_day_id: 'saved-shift', business_date: date, reason: 'Supplies', amount: 2, affects_profit: true },
    { id: 'open-only', business_day_id: 'later-shift', business_date: later, reason: 'Till transfer', amount: 8, affects_profit: false },
  ] as RevenueDeduction[]
  const closings = [
    { business_day_id: 'saved-shift', business_date: date, gross_sales: 100, cogs: 10, waste_cost: 0, overhead_cost: 20, revenue_deduction: 18, net_profit: 64 },
    { business_day_id: null, business_date: next, gross_sales: 0, cogs: 0, waste_cost: 0, overhead_cost: 22, revenue_deduction: 0, net_profit: -22 },
  ] as DailyStoreClosing[]
  const days = getDailyProfitReport([], [], [], [], date, later, [], [], null, deductions, closings)
  assert.deepEqual(days.map((day) => [day.businessDate, day.revenueDeduction, day.profitDeduction, day.fixedOverhead]), [
    [date, 23, 11, 20], [next, 0, 0, 22], [later, 8, 0, 0],
  ])
  const breakdown = getNetIncomeBreakdown(days, [])
  assert.equal(breakdown.unitemizedDeductions, 4)
  assert.equal(breakdown.unitemizedCashOnlyDeductions, 12)
  assert.equal(breakdown.totals.cashOnlyDeductions, 20)
})

test('a closed day keeps its booked overhead after stall settings change', () => {
  const [report] = getDailyProfitReport(
    costProducts, [], [], [], '2026-08-05', '2026-08-05',
    [{ key: 'rent', label: 'Rent', dailyRate: 300 }], ['2026-08-05'], null, [],
    [{ business_date: '2026-08-05', overhead_cost: 200, revenue_deduction: 0 }] as never,
  )
  assert.equal(report.fixedOverhead, 200)
  assert.equal(report.netProfit, -200)
})

test('clearing sales and operating history leaves no revenue, costs, or report days', () => {
  const reports = getDailyProfitReport(
    costProducts, [], [], [], '2026-09-07', '2026-09-13',
    [{ key: 'overhead', label: 'Daily overhead', dailyRate: 743.33 }], [],
  )

  assert.deepEqual(reports, [])
})

test('net income itemizes expenses while preserving booked overhead and deduction totals', () => {
  const closedDate = '2026-08-04'
  const openDate = '2026-08-05'
  const olderClosingDate = '2026-08-06'
  const outsideDate = '2026-08-07'
  const overheadItems = [
    { key: 'cashier', label: 'Cashier pay', dailyRate: 500 },
    { key: 'rent', label: 'Rent', dailyRate: 200 },
  ]
  const sale = (date: string, revenue: number, cost: number): Transaction => ({
    id: date, receipt_number: date, business_date: date, cogs: cost, status: 'completed',
    subtotal: revenue, total_amount: revenue, cash_received: revenue, change_amount: 0,
    occurred_at: `${date}T18:30:00Z`,
  })
  const deduction = (id: string, date: string, reason: string, amount: number, affectsProfit: boolean): RevenueDeduction => ({
    id, stall_id: 'stall', business_day_id: date, business_date: date,
    reason, amount, affects_profit: affectsProfit, cashier_id: 'cashier', occurred_at: `${date}T12:00:00Z`,
  })
  const closing = (date: string, overheadCost: number, taken: number): DailyStoreClosing => ({
    id: date, business_day_id: date, stall_id: 'stall', business_date: date, device_id: 'pos',
    gross_sales: 0, cogs: 0, waste_cost: 0, overhead_cost: overheadCost, revenue_deduction: taken,
    net_profit: 0, expected_cash: 0, collected_cash: 0, closed_at: `${date}T19:00:00Z`,
  })
  const movements: InventoryEntry[] = [{
    id: 'waste', business_date: closedDate, product_id: 'ingredient', quantity_delta: -2, unit_cost: 10,
    movement_type: 'adjustment', reason: 'Spoiled', reference_id: null, occurred_at: `${closedDate}T11:00:00Z`,
  }]
  const days = getDailyProfitReport(
    [], movements,
    [sale(closedDate, 2000, 200), sale(openDate, 900, 100), sale(outsideDate, 8000, 0)], [],
    closedDate, olderClosingDate, overheadItems, [closedDate, openDate, olderClosingDate, outsideDate],
    `${closedDate}T10:00:00Z`,
    [
      deduction('expense', closedDate, 'Cleaning supplies', 60, true),
      deduction('cash-only', closedDate, 'Till transfer', 100, false),
      deduction('cash-only-overhead', openDate, 'Cleaning supplies', 50, false),
      deduction('future', outsideDate, 'Outside period', 800, true),
      { ...deduction('before-reset', closedDate, 'Reset entry', 80, true), occurred_at: `${closedDate}T09:59:00Z` },
    ],
    [closing(closedDate, 450, 160), closing(olderClosingDate, 400, 30)],
  )
  const report = getNetIncomeBreakdown(days, overheadItems)

  assert.deepEqual(report.totals, {
    revenue: 2900, cogs: 300, wasteCost: 20, overhead: 1550, profitDeductions: 90,
    cashOnlyDeductions: 150, netIncome: 940,
  })
  assert.equal(report.configuredDays, 1)
  assert.deepEqual(report.configuredOverhead.map(({ label, total }) => [label, total]), [
    ['Cashier pay', 500], ['Rent', 200],
  ])
  assert.deepEqual(report.recordedOverhead, { days: 2, total: 850 })
  assert.deepEqual(report.deductions, [
    { reason: 'Cleaning supplies', expense: 60, cashOnly: 50 },
    { reason: 'Till transfer', expense: 0, cashOnly: 100 },
  ])
  assert.equal(report.unitemizedDeductions, 30)
})
