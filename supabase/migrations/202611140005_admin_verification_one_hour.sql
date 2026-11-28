create or replace function public.is_system_admin()
returns boolean language sql stable security definer set search_path = pg_catalog as $$
  select exists (
    select 1
    from private.active_app_session(private.request_identity_header('x-session-token')) s
    cross join private.admin_passkey_policy policy
    where s.role = 'system_admin' and (not policy.required or s.verified_at > now() - interval '1 hour')
  );
$$;
