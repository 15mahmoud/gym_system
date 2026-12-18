-- Separate private desktop upgrade only. Requires the owner to approve the new administration scope.
-- Apply as schema owner after Flyway v7. Never grant the desktop access to member records.
DO $desktop_scope$
BEGIN
    IF to_regrole('orbit_desktop_admin') IS NULL OR NOT EXISTS (
        SELECT 1 FROM public.flyway_schema_history WHERE version = '7' AND success
    ) THEN
        RAISE EXCEPTION 'Requires the existing private desktop role and NadiOrbit migration 7';
    END IF;
    GRANT UPDATE (archived) ON public.gyms TO orbit_desktop_admin;
    REVOKE ALL ON public.platform_gym_audit FROM orbit_desktop_admin;
    GRANT INSERT ON public.platform_gym_audit TO orbit_desktop_admin;
    GRANT USAGE ON SEQUENCE public.platform_gym_audit_id_seq TO orbit_desktop_admin;
    IF has_schema_privilege('orbit_desktop_admin','public','CREATE')
        OR has_table_privilege('orbit_desktop_admin','public.members','SELECT')
        OR has_table_privilege('orbit_desktop_admin','public.flyway_schema_history','UPDATE')
        OR has_table_privilege('orbit_desktop_admin','public.gyms','DELETE') THEN
        RAISE EXCEPTION 'Unexpected effective operator privileges; nothing applied';
    END IF;
END
$desktop_scope$;
