import assert from 'node:assert/strict'
import test from 'node:test'
import { getRevenueTrend } from './dashboard.ts'
import { getSalesReportRange } from './reporting-period.ts'
import type { Transaction } from './types'

test('day, month, and year selections resolve to inclusive calendar dates', () => {
  assert.deepEqual(getSalesReportRange({ period: 'day', value: '2026-11-15' }), {
    from: '2026-11-15', to: '2026-11-15',
  })
  assert.deepEqual(getSalesReportRange({ period: 'month', value: '2024-02' }), {
    from: '2024-02-01', to: '2024-02-29',
  })
  assert.deepEqual(getSalesReportRange({ period: 'month', value: '2026-02' }), {
    from: '2026-02-01', to: '2026-02-28',
  })
  assert.deepEqual(getSalesReportRange({ period: 'year', value: '2026' }), {
    from: '2026-01-01', to: '2026-12-31',
  })
})

test('invalid days and incomplete or inverted periods are excluded', () => {
  assert.equal(getSalesReportRange({ period: 'day', value: '2026-02-29' }), null)
  assert.equal(getSalesReportRange({ period: 'month', value: '2026-13' }), null)
  assert.equal(getSalesReportRange({ period: 'year', value: '202' }), null)
  assert.equal(getSalesReportRange({ period: 'custom', from: '2026-11-16', to: '2026-11-15' }), null)
})

test('annual revenue trend includes 12 monthly buckets and honors Manila operating dates', () => {
  const sales = [
    { status: 'completed', total_amount: 200, occurred_at: '2026-01-31T17:00:00Z', business_date: '2026-01-31' },
    { status: 'completed', total_amount: 300, occurred_at: '2026-01-31T17:30:00Z' },
    { status: 'voided', total_amount: 500, occurred_at: '2026-02-01T10:00:00Z' },
    { status: 'completed', total_amount: 600, occurred_at: '2026-12-31T16:30:00Z' },
  ] as Transaction[]
  const points = getRevenueTrend(sales, '2026-01-01', '2026-12-31', 'month')
  assert.equal(points.length, 12)
  assert.deepEqual(points[0], { date: '2026-01-01', revenue: 200, orders: 1 })
  assert.deepEqual(points[1], { date: '2026-02-01', revenue: 300, orders: 1 })
  assert.deepEqual(points[11], { date: '2026-12-01', revenue: 0, orders: 0 })
})
