-- The COGS column defaulted to zero on receipts created before cost snapshots.
create function private.ims_sale_cost(p_transaction_id uuid, p_booked_cost numeric)
returns numeric
language sql stable set search_path = pg_catalog as $$
  select case when p_booked_cost <> 0
    or exists (select 1 from private.pos_sale_uploads u
      where u.transaction_id = p_transaction_id and u.payload ? 'components')
    or exists (select 1 from public.sale_components c where c.transaction_id = p_transaction_id)
    then p_booked_cost
    else coalesce((select sum(i.quantity * p.cost_price)
      from public.transaction_items i
      join public.transactions t on t.id = i.transaction_id
      join public.products p on p.id = i.product_id and p.stall_id = t.stall_id
      where i.transaction_id = p_transaction_id and i.deleted_at is null), 0)
  end;
$$;

alter function public.get_ims_financial_snapshot(uuid) rename to get_ims_financial_snapshot_before_receipt_costs;
alter function public.get_ims_financial_snapshot_before_receipt_costs(uuid) set schema private;
revoke all on function private.get_ims_financial_snapshot_before_receipt_costs(uuid) from public, anon, authenticated;

create function public.get_ims_financial_snapshot(p_stall_id uuid)
returns jsonb
language plpgsql stable security definer set search_path = pg_catalog as $$
declare
  result jsonb := private.get_ims_financial_snapshot_before_receipt_costs(p_stall_id);
begin
  result := jsonb_set(result, '{transactions}', coalesce((
    select jsonb_agg(item || jsonb_build_object('cogs', private.ims_sale_cost(
      (item->>'id')::uuid, (item->>'cogs')::numeric
    )) order by item->>'id')
    from jsonb_array_elements(result->'transactions') item
  ), '[]'::jsonb));
  return jsonb_set(result, '{transaction_items}', coalesce((
    select jsonb_agg(item || jsonb_build_object('catalog_product_name', p.name) order by item->>'id')
    from jsonb_array_elements(result->'transaction_items') item
    left join public.products p on p.id = (item->>'product_id')::uuid and p.stall_id = p_stall_id
  ), '[]'::jsonb));
end;
$$;

revoke all on function public.get_ims_financial_snapshot(uuid) from public, anon, authenticated;
grant execute on function public.get_ims_financial_snapshot(uuid) to anon, authenticated;

-- Recovery closes use the assigned operating day for profit and the payout day for drawer cash.
create function private.ims_day_financials(p_day public.business_days)
returns table (gross_sales numeric, cogs numeric, waste_cost numeric, revenue_deduction numeric,
  profit_deduction numeric, expected_cash numeric)
language sql stable set search_path = pg_catalog as $$
  with sales as (
    select coalesce(sum(t.total_amount) filter (where t.status = 'completed'), 0) as gross,
      coalesce(sum(t.total_amount) filter (where t.status <> 'voided'), 0) as drawer_sales,
      coalesce(sum(private.ims_sale_cost(t.id, t.cogs)) filter (where t.status = 'completed'), 0) as sale_cost
    from public.transactions t
    where t.stall_id = (p_day).stall_id and t.deleted_at is null and (t.business_day_id = (p_day).id
      or (t.business_day_id is null and (t.occurred_at at time zone 'Asia/Manila')::date = (p_day).business_date))
  ), deductions as (
    select coalesce(sum(d.amount), 0) as cash_taken,
      coalesce(sum(d.amount) filter (where d.affects_profit), 0) as expenses
    from public.revenue_deductions d where d.business_day_id = (p_day).id and d.stall_id = (p_day).stall_id
  ), adjustments as (
    select coalesce(sum(-l.quantity_delta * coalesce(l.unit_cost,
      p.cost_price / nullif(p.pack_size * p.conversion_rate, 0), 0)), 0) as cost
    from public.inventory_ledger l
    join public.products p on p.id = l.product_id
    join public.stalls s on s.id = l.stall_id
    where l.stall_id = (p_day).stall_id and l.deleted_at is null and l.movement_type = 'adjustment'
      and l.quantity_delta < 0 and l.reason is distinct from 'System administrator stock reset'
      and l.occurred_at > coalesce(s.financial_report_reset_at, '-infinity'::timestamptz)
      and (l.business_day_id = (p_day).id or (l.business_day_id is null
        and (l.occurred_at at time zone 'Asia/Manila')::date = (p_day).business_date))
  ), reversals as (
    select coalesce(sum(c.cost_total), 0) as cost
    from public.sale_reversals r join public.sale_components c on c.transaction_id = r.transaction_id
    where r.original_day_id = (p_day).id and r.stall_id = (p_day).stall_id and not r.restock
  ), payouts as (
    select coalesce(sum(r.cash_returned), 0) as cash_returned
    from public.sale_reversals r where r.payout_day_id = (p_day).id and r.stall_id = (p_day).stall_id and r.kind = 'refund'
  )
  select sales.gross, round(sales.sale_cost + private.powder_opening_cost((p_day).id), 2),
    round(adjustments.cost + reversals.cost, 2), deductions.cash_taken, deductions.expenses,
    sales.drawer_sales - deductions.cash_taken - payouts.cash_returned
  from sales cross join deductions cross join adjustments cross join reversals cross join payouts;
$$;

revoke all on function private.ims_sale_cost(uuid, numeric), private.ims_day_financials(public.business_days)
  from public, anon, authenticated;

create or replace function public.admin_close_open_business_day(
  p_business_day_id uuid, p_collected_cash numeric, p_reason text
)
returns jsonb
language plpgsql security definer set search_path = pg_catalog as $$
declare
  day_row public.business_days%rowtype;
  totals record;
  overhead numeric(12,2);
  close_time timestamptz;
  close_reason text := nullif(trim(p_reason), '');
  closing_id uuid := gen_random_uuid();
begin
  if not public.can_manage_stall((select d.stall_id from public.business_days d where d.id = p_business_day_id)) then
    raise exception 'FORBIDDEN' using errcode = '42501';
  end if;
  if p_collected_cash is null or p_collected_cash < 0 or p_collected_cash = 'NaN'::numeric then
    raise exception 'Enter the physical cash count (zero or more).' using errcode = '22023';
  end if;
  if length(coalesce(close_reason, '')) < 10 then
    raise exception 'Explain why IMS is closing this day; enter at least 10 characters.' using errcode = '22023';
  end if;

  select * into day_row from public.business_days where id = p_business_day_id for update;
  if not found or day_row.deleted_at is not null then
    raise exception 'OPERATING_DAY_NOT_FOUND' using errcode = 'P0002';
  end if;
  if day_row.closed_at is not null then
    raise exception 'OPERATING_DAY_ALREADY_CLOSED' using errcode = '23505';
  end if;
  if exists (select 1 from public.daily_store_closings c where c.stall_id = day_row.stall_id and c.business_date = day_row.business_date) then
    raise exception 'A daily closing already exists for this operating day.' using errcode = '23505';
  end if;

  select * into strict totals from private.ims_day_financials(day_row);
  select coalesce(sum((item->>'dailyRate')::numeric), 0) into overhead
  from public.stalls s, jsonb_array_elements(s.overhead_config) item where s.id = day_row.stall_id;
  close_time := clock_timestamp();

  update public.business_days set closed_at = close_time, closing_cash_total = p_collected_cash,
    closing_notes = 'Closed from IMS: ' || close_reason where id = day_row.id;
  update public.devices set is_active = false where id = day_row.device_id and is_active and deleted_at is null;

  insert into public.daily_store_closings (id, stall_id, business_day_id, business_date, gross_sales, cogs,
    waste_cost, overhead_cost, revenue_deduction, deduction_reason, net_profit, expected_cash, collected_cash,
    device_id, closed_at)
  values (closing_id, day_row.stall_id, day_row.id, day_row.business_date, totals.gross_sales, totals.cogs,
    totals.waste_cost, overhead, totals.revenue_deduction,
    case when totals.revenue_deduction > 0 then 'See recorded deductions' end,
    totals.gross_sales - totals.cogs - totals.waste_cost - overhead - totals.profit_deduction,
    totals.expected_cash, p_collected_cash, day_row.device_id, close_time);

  insert into public.security_audit_log (actor_user_id, stall_id, action, target_type, target_id, details)
  values (public.current_app_user_id(), day_row.stall_id, 'business_day.admin_closed', 'business_day', day_row.id::text,
    jsonb_build_object('business_date', day_row.business_date, 'collected_cash', p_collected_cash,
      'server_known_sales', totals.gross_sales, 'server_known_deductions', totals.revenue_deduction,
      'deactivated_device_id', day_row.device_id, 'reason', close_reason));

  return jsonb_build_object('status', 'closed', 'business_day_id', day_row.id,
    'closing_id', closing_id, 'server_known_sales', totals.gross_sales,
    'server_known_deductions', totals.revenue_deduction, 'collected_cash', p_collected_cash);
end;
$$;

-- Repair derived figures for recorded IMS recovery closings using their booked overhead.
with corrected as (
  select c.id, totals.*, totals.gross_sales - totals.cogs - totals.waste_cost - c.overhead_cost -
    totals.profit_deduction as net_profit,
    jsonb_build_object('gross_sales', c.gross_sales, 'cogs', c.cogs, 'waste_cost', c.waste_cost,
      'net_profit', c.net_profit, 'expected_cash', c.expected_cash) as previous_totals
  from public.daily_store_closings c
  join public.business_days d on d.id = c.business_day_id and d.stall_id = c.stall_id
    and d.closed_at = c.closed_at and d.deleted_at is null
  cross join lateral private.ims_day_financials(d) totals
  where exists (select 1 from public.security_audit_log a where a.stall_id = d.stall_id
    and a.action = 'business_day.admin_closed' and a.target_id = d.id::text)
), repaired as (
  update public.daily_store_closings c set gross_sales = n.gross_sales, cogs = n.cogs,
    waste_cost = n.waste_cost, net_profit = n.net_profit, expected_cash = n.expected_cash
  from corrected n where c.id = n.id and (c.gross_sales, c.cogs, c.waste_cost, c.net_profit, c.expected_cash)
    is distinct from (n.gross_sales, n.cogs, n.waste_cost, n.net_profit, n.expected_cash)
  returning c.*, n.previous_totals
)
insert into public.security_audit_log (stall_id, action, target_type, target_id, details)
select stall_id, 'business_day.admin_close_totals_corrected', 'business_day', business_day_id::text,
  jsonb_build_object('closing_id', id, 'business_date', business_date, 'previous_totals', previous_totals,
    'corrected_totals', jsonb_build_object('gross_sales', gross_sales, 'cogs', cogs, 'waste_cost', waste_cost,
      'net_profit', net_profit, 'expected_cash', expected_cash))
from repaired;
