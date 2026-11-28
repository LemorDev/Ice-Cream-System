begin;
set local search_path = public, extensions;

do $$
declare
  stall_id uuid := gen_random_uuid();
  admin_id uuid := gen_random_uuid();
  owner_id uuid := gen_random_uuid();
  cashier_id uuid := gen_random_uuid();
  device_id uuid := gen_random_uuid();
  day_id uuid := gen_random_uuid();
  prior_day_id uuid := gen_random_uuid();
  sale_id uuid := gen_random_uuid();
  legacy_id uuid := gen_random_uuid();
  zero_cost_id uuid := gen_random_uuid();
  refund_id uuid := gen_random_uuid();
  prior_refund_id uuid := gen_random_uuid();
  product_id uuid := gen_random_uuid();
  ingredient_id uuid := gen_random_uuid();
  powder_id uuid := gen_random_uuid();
  revision_id uuid := gen_random_uuid();
  opening_date date := (now() at time zone 'Asia/Manila')::date - 1;
  midnight timestamptz := (opening_date + 1)::timestamp at time zone 'Asia/Manila';
  admin_token text := encode(gen_random_bytes(32), 'hex');
  owner_token text := encode(gen_random_bytes(32), 'hex');
  cashier_token text := encode(gen_random_bytes(32), 'hex');
  result jsonb;
begin
  insert into public.stalls(id, name, code, overhead_config) values (stall_id, 'Admin close fixture',
    'CLOSE-' || substr(stall_id::text, 1, 8), '[{"key":"rent","label":"Rent","dailyRate":17.35}]');
  insert into public.app_users(id, stall_id, email, display_name, role, password_hash) values
    (admin_id, stall_id, admin_id::text || '@example.invalid', 'Admin', 'system_admin', 'unused'),
    (owner_id, stall_id, owner_id::text || '@example.invalid', 'Owner', 'owner', 'unused'),
    (cashier_id, stall_id, cashier_id::text || '@example.invalid', 'Cashier', 'cashier', 'unused');
  insert into public.owner_stall_access(user_id, stall_id) values (owner_id, stall_id);
  insert into public.app_sessions(user_id, token_hash, expires_at) values
    (admin_id, encode(digest(admin_token, 'sha256'), 'hex'), now() + interval '1 hour'),
    (owner_id, encode(digest(owner_token, 'sha256'), 'hex'), now() + interval '1 hour'),
    (cashier_id, encode(digest(cashier_token, 'sha256'), 'hex'), now() + interval '1 hour');
  insert into public.devices(id, stall_id, device_name, activation_code_hash, hardware_id, is_active)
    values (device_id, stall_id, 'Uninstalled POS', 'admin-close-' || device_id::text, 'uninstalled-' || device_id::text, true);
  insert into public.business_days(id, stall_id, device_id, cashier_id, business_date, opened_at)
    values (day_id, stall_id, device_id, cashier_id, opening_date, midnight - interval '6 hours');
  insert into public.business_days(id, stall_id, device_id, cashier_id, business_date, opened_at, closed_at)
    values (prior_day_id, stall_id, device_id, cashier_id, opening_date - 1, midnight - interval '30 hours', midnight - interval '20 hours');

  insert into public.products(id, stall_id, sku, name, unit, base_unit, product_type, is_sellable, cost_price, deleted_at)
    values (product_id, stall_id, 'CLOSE-SERVE', 'Archived cone', 'piece', 'piece', 'sellable', true, 4.125, now());
  insert into public.products(id, stall_id, sku, name, unit, base_unit, product_type, is_sellable, cost_price)
    values (ingredient_id, stall_id, 'CLOSE-STOCK', 'Test ingredient', 'piece', 'piece', 'raw', false, 4.125);
  insert into public.products(id, stall_id, sku, name, unit, base_unit, product_type, is_sellable,
    tracks_powder_packs, purchase_unit_name, cost_price)
    values (powder_id, stall_id, 'CLOSE-POWDER', 'Test powder', 'piece', 'piece', 'raw', false, true, 'Pack', 8);

  insert into public.transactions(id, stall_id, business_day_id, device_id, cashier_id, receipt_number,
    subtotal, total_amount, cogs, status, occurred_at) values
    (sale_id, stall_id, day_id, device_id, cashier_id, 'OVERNIGHT-SALE', 120.15, 120.15, 17.25, 'completed', midnight),
    (legacy_id, stall_id, null, device_id, cashier_id, 'LEGACY-SALE', 20, 20, 0, 'completed', midnight - interval '1 hour'),
    (zero_cost_id, stall_id, day_id, device_id, cashier_id, 'ZERO-COST', 12, 12, 0, 'completed', midnight - interval '1 hour'),
    (refund_id, stall_id, day_id, device_id, cashier_id, 'SAME-DAY-REFUND', 18, 18, 3, 'refunded', midnight - interval '2 hours'),
    (prior_refund_id, stall_id, prior_day_id, device_id, cashier_id, 'PRIOR-REFUND', 25, 25, 1, 'refunded', midnight - interval '21 hours'),
    (gen_random_uuid(), stall_id, prior_day_id, device_id, cashier_id, 'PRIOR-SALE', 999, 999, 30, 'completed', midnight - interval '21 hours'),
    (gen_random_uuid(), stall_id, day_id, device_id, cashier_id, 'VOID', 7, 7, 1, 'voided', midnight - interval '1 hour');
  insert into public.transaction_items(transaction_id, product_id, product_name, quantity, unit_price, line_total)
    values (legacy_id, product_id, 'Archived cone + Add-on', 2, 10, 20),
      (zero_cost_id, product_id, 'Archived cone', 1, 12, 12);
  insert into private.pos_catalog_revisions(id, stall_id, device_id, fingerprint, catalog, valid_until)
    values (revision_id, stall_id, device_id, 'admin-close-finance-fixture', '{"products":[],"recipes":[]}', now() + interval '1 hour');
  insert into private.pos_sale_uploads(transaction_id, stall_id, payload) values
    (legacy_id, stall_id, jsonb_build_object('catalog_revision_id', revision_id, 'device_id', device_id, 'items', '[]'::jsonb)),
    (zero_cost_id, stall_id, jsonb_build_object('catalog_revision_id', revision_id, 'device_id', device_id, 'items', '[]'::jsonb, 'components', '[]'::jsonb));
  insert into public.sale_components(transaction_id, product_id, ledger_id, quantity, cost_total)
    values (refund_id, ingredient_id, gen_random_uuid(), 1, 3);
  insert into public.sale_reversals(id, transaction_id, stall_id, original_day_id, payout_day_id, cashier_id,
    kind, reason, restock, cash_returned, occurred_at, payload) values
    (gen_random_uuid(), refund_id, stall_id, day_id, day_id, cashier_id, 'refund', 'Wasted sale', false, 18, midnight, '{}'),
    (gen_random_uuid(), prior_refund_id, stall_id, prior_day_id, day_id, cashier_id, 'refund', 'Returned sale', true, 25, midnight, '{}');

  insert into public.inventory_ledger(stall_id, business_day_id, product_id, quantity_delta,
    sealed_packs_delta, unit_cost, movement_type, reason, occurred_at) values
    (stall_id, day_id, powder_id, 2, 0, 8, 'receive', 'Delivery', midnight - interval '2 hours'),
    (stall_id, day_id, powder_id, -1, -1, 6.33, 'pack_unsealed', 'Opened powder', midnight),
    (stall_id, day_id, ingredient_id, -1, 0, 1.005, 'adjustment', 'Spoiled', midnight),
    (stall_id, day_id, ingredient_id, -10, 0, 5, 'adjustment', 'System administrator stock reset', midnight),
    (stall_id, prior_day_id, ingredient_id, -1, 0, 99, 'adjustment', 'Prior shift spoilage', midnight - interval '21 hours');
  insert into public.revenue_deductions(id, stall_id, business_day_id, amount, reason, cashier_id, occurred_at, affects_profit)
    values (gen_random_uuid(), stall_id, day_id, 5, 'Supplies', cashier_id, midnight, true),
      (gen_random_uuid(), stall_id, day_id, 7, 'Till transfer', cashier_id, midnight, false);

  perform set_config('request.headers', jsonb_build_object('x-session-token', cashier_token)::text, true);
  begin
    perform public.admin_close_open_business_day(day_id, 0, 'Phone was uninstalled and local data is lost.');
    raise exception 'Cashier was allowed to remotely close a day';
  exception when insufficient_privilege then null;
  end;

  perform set_config('request.headers', jsonb_build_object('x-session-token', admin_token)::text, true);
  begin
    perform public.admin_close_open_business_day(day_id, 0, 'short');
    raise exception 'Uninformative close reason was accepted';
  exception when sqlstate '22023' then null;
  end;
  result := public.admin_close_open_business_day(day_id, 123.45, 'Development APK was uninstalled and its local queue is unavailable.');

  if result ->> 'status' <> 'closed'
    or (result->>'server_known_sales')::numeric is distinct from 152.15
    or not exists (select 1 from public.business_days where id = day_id and closed_at is not null and closing_cash_total = 123.45)
    or (select is_active from public.devices where id = device_id)
    or not exists (select 1 from public.daily_store_closings where business_day_id = day_id
      and collected_cash = 123.45 and expected_cash = 115.15 and gross_sales = 152.15
      and cogs = 31.83 and waste_cost = 4.01 and overhead_cost = 17.35 and revenue_deduction = 12 and net_profit = 93.96)
    or not exists (select 1 from public.security_audit_log where target_id = day_id::text and action = 'business_day.admin_closed') then
    raise exception 'Admin close did not close, reconcile, deactivate, and audit the open day';
  end if;

  perform set_config('request.headers', jsonb_build_object('x-session-token', owner_token)::text, true);
  result := public.get_ims_financial_snapshot(stall_id);
  if not exists (select 1 from jsonb_array_elements(result->'transactions') t
      where t->>'id' = legacy_id::text and (t->>'cogs')::numeric = 8.25)
    or not exists (select 1 from jsonb_array_elements(result->'transactions') t
      where t->>'id' = zero_cost_id::text and (t->>'cogs')::numeric = 0)
    or not exists (select 1 from jsonb_array_elements(result->'transaction_items') i
      where i->>'transaction_id' = legacy_id::text and i->>'catalog_product_name' = 'Archived cone') then
    raise exception 'Owner snapshot did not preserve legacy estimated cost, genuine zero cost and archived product names';
  end if;
end $$;

rollback;
