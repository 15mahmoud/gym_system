-- Apply as the schema owner after Flyway version 7 succeeds.
-- Existing hosted runtime only; no desktop operator or member-data privileges are granted here.
DO $release_grants$
BEGIN
    IF to_regrole('orbit_app') IS NULL OR NOT EXISTS (
        SELECT 1 FROM public.flyway_schema_history WHERE version = '7' AND success
    ) THEN
        RAISE EXCEPTION 'Apply only to the prepared NadiOrbit runtime after Flyway migration 7';
    END IF;
    GRANT SELECT, INSERT, UPDATE ON TABLE public.attendance_codes TO orbit_app;
    GRANT USAGE ON SEQUENCE public.attendance_codes_id_seq TO orbit_app;
    GRANT INSERT ON TABLE public.gym_member_audit TO orbit_app;
    GRANT USAGE ON SEQUENCE public.gym_member_audit_id_seq TO orbit_app;
    REVOKE ALL ON public.flyway_schema_history FROM orbit_app;
    IF has_schema_privilege('orbit_app','public','CREATE')
        OR has_table_privilege('orbit_app','public.flyway_schema_history','SELECT')
        OR has_table_privilege('orbit_app','public.flyway_schema_history','UPDATE') THEN
        RAISE EXCEPTION 'Unexpected effective runtime privileges; nothing applied';
    END IF;
END
$release_grants$;
