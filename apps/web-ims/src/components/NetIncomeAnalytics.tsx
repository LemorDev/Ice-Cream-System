import type { getNetIncomeBreakdown } from '../lib/dashboard'
import { formatFinancialAmount } from '../lib/privacy'
import { Panel } from './ui'

export function NetIncomeAnalytics({ breakdown, amountsVisible }: {
  breakdown: ReturnType<typeof getNetIncomeBreakdown>
  amountsVisible: boolean
}) {
  const { totals, configuredDays, configuredOverhead, recordedOverhead, deductions, unitemizedDeductions, unitemizedCashOnlyDeductions } = breakdown
  const money = (value: number) => formatFinancialAmount(value, amountsVisible)
  const hasUnitemizedDeductions = unitemizedDeductions > 0 || unitemizedCashOnlyDeductions > 0
  const incomeLines = [
    { label: 'Revenue', amount: totals.revenue },
    { label: 'Cost of goods sold', amount: -totals.cogs },
    { label: 'Waste', amount: -totals.wasteCost },
    { label: 'Daily operating expenses', amount: -totals.overhead },
    { label: 'POS deductions that affect income', amount: -totals.profitDeductions },
  ]
  const incomeColor = !amountsVisible || totals.netIncome >= 0 ? 'text-[#220046]' : 'text-red-800'

  return (
    <Panel title="Net income analytics">
      <div className="grid items-start gap-5 lg:grid-cols-[minmax(0,1fr)_minmax(0,1.25fr)]">
        <dl className="rounded-2xl border border-[#eadcff] bg-[#fbf8ff] px-4">
          {incomeLines.map(({ label, amount }) => (
            <div key={label} className="flex items-start justify-between gap-3 border-b border-violet-100 py-3 text-sm">
              <dt className="text-slate-700">{label}</dt>
              <dd className="text-right font-semibold tabular-nums text-[#39235f]">{money(amount || 0)}</dd>
            </div>
          ))}
          <div className={`flex items-baseline justify-between gap-3 py-4 font-bold ${incomeColor}`}>
            <dt>Net income</dt>
            <dd className="text-right text-xl tabular-nums">{money(totals.netIncome)}</dd>
          </div>
        </dl>

        <div className="space-y-5">
          <div>
            <h3 className="font-semibold text-[#220046]">Daily operating expenses</h3>
            {configuredDays > 0 && (
              <p className="mt-1 text-sm text-slate-600">
                Configured rates applied to {configuredDays} {configuredDays === 1 ? 'day' : 'days'} without a saved closing.
              </p>
            )}
            <dl className="mt-1 divide-y divide-slate-100 text-sm">
              {configuredOverhead.map((item) => (
                <div key={item.key} className="flex items-start justify-between gap-3 py-2">
                  <dt className="min-w-0 break-words text-slate-700">
                    {item.label}
                    <span className="block text-xs text-slate-600">{money(item.dailyRate)} per day</span>
                  </dt>
                  <dd className="text-right font-semibold tabular-nums">{money(item.total)}</dd>
                </div>
              ))}
              {recordedOverhead.days > 0 && (
                <div className="flex items-start justify-between gap-3 py-2">
                  <dt className="text-slate-700">Overhead saved at closing ({recordedOverhead.days} {recordedOverhead.days === 1 ? 'day' : 'days'})</dt>
                  <dd className="text-right font-semibold tabular-nums">{money(recordedOverhead.total)}</dd>
                </div>
              )}
            </dl>
            {configuredDays === 0 && recordedOverhead.days === 0 && (
              <p className="mt-1 text-sm text-slate-600">No operating expenses in this period.</p>
            )}
          </div>

          <div className="border-t border-violet-100 pt-4">
            <h3 className="font-semibold text-[#220046]">POS deductions</h3>
            {deductions.length > 0 && (
              <>
                <p className="mt-1 text-sm text-slate-600">Cash-only deductions affect the drawer balance.</p>
                <table aria-label="POS deductions by reason" className="mt-2 w-full table-fixed text-sm">
                  <thead className="border-b border-slate-200 text-slate-600">
                    <tr>
                      <th scope="col" className="w-2/5 py-2 text-left font-medium">Reason</th>
                      <th scope="col" className="py-2 text-right font-medium">Expense</th>
                      <th scope="col" className="py-2 text-right font-medium">Cash only</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-slate-100">
                    {deductions.map(({ reason, expense, cashOnly }) => (
                      <tr key={reason}>
                        <th scope="row" className="break-words py-2 pr-1 text-left font-normal text-slate-700">{reason}</th>
                        <td className="break-words py-2 pl-1 text-right font-semibold tabular-nums">{money(expense)}</td>
                        <td className="break-words py-2 pl-1 text-right font-semibold tabular-nums">{money(cashOnly)}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </>
            )}
            {hasUnitemizedDeductions && (
              <dl className="mt-1 divide-y divide-slate-100 text-sm">
                {unitemizedDeductions > 0 && <div className="flex justify-between gap-3 py-2">
                  <dt className="text-slate-700">Unitemized POS expenses</dt>
                  <dd className="text-right font-semibold tabular-nums">{money(unitemizedDeductions)}</dd>
                </div>}
                {unitemizedCashOnlyDeductions > 0 && <div className="flex justify-between gap-3 py-2">
                  <dt className="text-slate-700">Unitemized cash-only deductions</dt>
                  <dd className="text-right font-semibold tabular-nums">{money(unitemizedCashOnlyDeductions)}</dd>
                </div>}
              </dl>
            )}
            {deductions.length === 0 && !hasUnitemizedDeductions && (
              <p className="mt-1 text-sm text-slate-600">No POS deductions in this period.</p>
            )}
            {(deductions.length > 0 || hasUnitemizedDeductions) && (
              <dl className="mt-1 flex items-start justify-between gap-3 border-t border-slate-100 pt-2 text-sm font-semibold">
                <dt>Total POS deductions</dt>
                <dd className="text-right tabular-nums">{money(totals.profitDeductions + totals.cashOnlyDeductions)}</dd>
              </dl>
            )}
          </div>
        </div>
      </div>
    </Panel>
  )
}
