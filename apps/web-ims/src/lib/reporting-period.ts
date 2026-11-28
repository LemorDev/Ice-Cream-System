export type SalesReportPeriod = 'day' | 'month' | 'year' | 'custom'

type DateRange = { from: string; to: string }
type PeriodSelection = ({ period: 'custom' } & DateRange)
  | { period: Exclude<SalesReportPeriod, 'custom'>; value: string }

function isDateKey(value: string) {
  if (!/^(?!0000)\d{4}-\d{2}-\d{2}$/.test(value)) return false
  const date = new Date(`${value}T00:00:00Z`)
  return Number.isFinite(date.getTime()) && date.toISOString().slice(0, 10) === value
}

export function getSalesReportRange(selection: PeriodSelection): DateRange | null {
  if (selection.period === 'custom') {
    const { from, to } = selection
    return isDateKey(from) && isDateKey(to) && from <= to ? { from, to } : null
  }

  const { period, value } = selection
  if (period === 'day') return isDateKey(value) ? { from: value, to: value } : null
  if (period === 'year') {
    const from = `${value}-01-01`
    return isDateKey(from) ? { from, to: `${value}-12-31` } : null
  }

  const from = `${value}-01`
  if (!isDateKey(from)) return null
  const lastDay = new Date(`${from}T00:00:00Z`)
  lastDay.setUTCMonth(lastDay.getUTCMonth() + 1, 0)
  return { from, to: lastDay.toISOString().slice(0, 10) }
}
