-- Run only against a disposable database.
begin;
set local search_path = public, extensions;
do $$
declare
  stall uuid := gen_random_uuid();
  other_stall uuid := gen_random_uuid();
  cashier uuid := gen_random_uuid();
  admin_id uuid := gen_random_uuid();
  device uuid := gen_random_uuid();
  other_device uuid := gen_random_uuid();
  day_id uuid := gen_random_uuid();
  closing_id uuid := gen_random_uuid();
  ingredient uuid := gen_random_uuid();
  today date := (statement_timestamp() at time zone 'Asia/Manila')::date;
  closed_time timestamptz := (today::timestamp at time zone 'Asia/Manila') + interval '1 hour';
  cashier_token text := encode(gen_random_bytes(32), 'hex');
  admin_token text := encode(gen_random_bytes(32), 'hex');
  cashier_headers text := jsonb_build_object('x-session-token', cashier_token, 'x-device-id', 'analytics-pos');
  result jsonb;
begin
  insert into public.stalls(id, name, code, overhead_config) values
    (stall, 'Net income fixture', 'NET-' || left(stall::text, 8), '[{"key":"rent","label":"Rent","dailyRate":17.35}]'),
    (other_stall, 'Other fixture stall', 'OTHER-' || left(other_stall::text, 8), '[]');
  insert into public.app_users(id, stall_id, email, employee_id, display_name, role, password_hash) values
    (cashier, stall, null, 'NETCASHIER', 'Cashier', 'cashier', 'unused'),
    (admin_id, stall, admin_id::text || '@example.invalid', null, 'Admin', 'system_admin', 'unused');
  insert into public.app_sessions(user_id, token_hash, expires_at) values
    (cashier, encode(digest(cashier_token, 'sha256'), 'hex'), now() + interval '1 hour'),
    (admin_id, encode(digest(admin_token, 'sha256'), 'hex'), now() + interval '1 hour');
  insert into public.devices(id, stall_id, device_name, activation_code_hash, hardware_id) values
    (device, stall, 'Analytics POS', 'net-fixture-device', 'analytics-pos'),
    (other_device, other_stall, 'Other POS', 'net-fixture-other-device', 'analytics-other-pos');

  -- A sale after Manila midnight belongs to the operating day that opened the day before.
  insert into public.business_days(id, stall_id, device_id, cashier_id, business_date, opened_at, closed_at)
    values (day_id, stall, device, cashier, today - 1, closed_time - interval '8 hours', closed_time);
  insert into public.transactions(stall_id, business_day_id, device_id, cashier_id, receipt_number,
    subtotal, total_amount, cogs, occurred_at)
    values (stall, day_id, device, cashier, 'NET-FIXTURE', 100, 100, 30, closed_time - interval '10 minutes');
  insert into public.products(id, stall_id, sku, name, unit, base_unit, product_type, is_sellable)
    values (ingredient, stall, 'NET-INGREDIENT', 'Test ingredient', 'piece', 'piece', 'raw', false);
  insert into public.inventory_ledger(stall_id, business_day_id, product_id, quantity_delta, unit_cost, movement_type, occurred_at)
    values (stall, day_id, ingredient, -1, 2.25, 'adjustment', closed_time - interval '5 minutes');
  insert into public.revenue_deductions(id, stall_id, business_day_id, amount, reason, cashier_id, occurred_at, affects_profit) values
    (gen_random_uuid(), stall, day_id, 5, 'Operating expense', cashier, closed_time - interval '15 minutes', true),
    (gen_random_uuid(), stall, day_id, 7, 'Cash transfer', cashier, closed_time - interval '15 minutes', false);
  perform set_config('request.headers', cashier_headers, true);
  result := public.push_daily_store_closing_v2(jsonb_build_object(
    'id', closing_id, 'stall_id', stall, 'business_day_id', day_id, 'device_id', device,
    'business_date', today - 1, 'closed_at', closed_time, 'gross_sales', 100, 'cogs', 30,
    'waste_cost', 2.25, 'expected_cash', 88, 'collected_cash', 88, 'revenue_deduction', 12,
    'sale_count', 1, 'movement_count', 1, 'deduction_count', 2, 'reversal_count', 0
  ));
  if result->>'status' is distinct from 'accepted' then raise exception 'Fixture closing was not booked'; end if;
  update public.stalls set overhead_config = '[]' where id = stall;

  insert into public.business_days(id, stall_id, device_id, cashier_id, business_date, opened_at, closed_at, deleted_at)
  select gen_random_uuid(), stall, device, cashier, today + sample.day_offset, closed_time + (sample.day_offset - 1) * interval '1 day',
    case when not sample.still_open then closed_time + sample.day_offset * interval '1 day' end,
    case when sample.archived then closed_time end
  from (values (-30, false, false), (-29, false, false), (-4, false, true),
    (-3, false, false), (0, true, false), (1, false, false)) sample(day_offset, still_open, archived);
  insert into public.business_days(id, stall_id, device_id, cashier_id, business_date, opened_at, closed_at)
    values (gen_random_uuid(), other_stall, other_device, cashier, today - 1, closed_time - interval '8 hours', closed_time);
  insert into public.daily_store_closings(stall_id, business_day_id, business_date, device_id, closed_at, net_profit)
  select d.stall_id, d.id, d.business_date, d.device_id, coalesce(d.closed_at, closed_time),
    case d.business_date when today - 29 then -2.37 when today - 3 then 0 else 999 end
  from public.business_days d where d.stall_id in (stall, other_stall) and d.id <> day_id;
  insert into public.daily_store_closings(stall_id, business_date, device_id, closed_at, net_profit)
    values (stall, today - 5, device, closed_time - interval '5 days', 999);

  result := public.get_pos_net_income();
  if result->>'stall_id' is distinct from stall::text or result->>'device_id' is distinct from device::text
    or result->>'updated_at' is null or result->'days' is distinct from jsonb_build_array(
      jsonb_build_object('business_date', today - 29, 'net_income_cents', -237),
      jsonb_build_object('business_date', today - 3, 'net_income_cents', 0),
      jsonb_build_object('business_date', today - 1, 'net_income_cents', 4540)
    ) then
    raise exception 'POS analytics did not return the exact booked net income by operating date: %', result;
  end if;

  perform set_config('request.headers', replace(cashier_headers, 'analytics-pos', 'analytics-other-pos'), true);
  begin
    perform public.get_pos_net_income();
    raise exception 'Net income accepted another stall''s device';
  exception when insufficient_privilege then null;
  end;

  perform set_config('request.headers', replace(cashier_headers, cashier_token, admin_token), true);
  begin
    perform public.get_pos_net_income();
    raise exception 'Net income accepted a non-cashier';
  exception when insufficient_privilege then null;
  end;

  perform set_config('request.headers', cashier_headers, true);
  update public.devices set is_active = false where id = device;
  begin
    perform public.get_pos_net_income();
    raise exception 'Net income accepted a deactivated device';
  exception when insufficient_privilege then null;
  end;
end;
$$;
rollback;
