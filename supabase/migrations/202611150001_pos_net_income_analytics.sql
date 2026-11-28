-- POS analytics use the reconciled IMS figures, including booked overhead.
create function public.get_pos_net_income()
returns jsonb
language plpgsql stable security definer set search_path = pg_catalog as $$
declare
  stall_value uuid := public.current_app_stall_id();
  device_value uuid;
  business_today date := (statement_timestamp() at time zone 'Asia/Manila')::date;
begin
  select d.id into device_value
  from public.devices d
  where d.stall_id = stall_value
    and d.hardware_id = private.request_identity_header('x-device-id')
    and public.active_pos_device(d.id);
  if not found then
    raise exception 'ACTIVE_CASHIER_DEVICE_REQUIRED' using errcode = '42501';
  end if;

  return jsonb_build_object(
    'stall_id', stall_value,
    'device_id', device_value,
    'updated_at', statement_timestamp(),
    'days', coalesce((
      select jsonb_agg(jsonb_build_object(
        'business_date', c.business_date,
        'net_income_cents', (c.net_profit * 100)::bigint
      ) order by c.business_date)
      from public.daily_store_closings c
      join public.business_days d on d.id = c.business_day_id
        and d.stall_id = c.stall_id and d.business_date = c.business_date
        and d.closed_at = c.closed_at and d.deleted_at is null
      where c.stall_id = stall_value and c.business_date between business_today - 29 and business_today
    ), '[]'::jsonb)
  );
end;
$$;

revoke all on function public.get_pos_net_income() from public, anon, authenticated;
grant execute on function public.get_pos_net_income() to anon, authenticated;
