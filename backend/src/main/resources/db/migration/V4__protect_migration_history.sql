-- The runtime may use business tables but must not edit the schema version ledger.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_catalog.pg_roles WHERE rolname = 'orbit_app') THEN
        EXECUTE 'REVOKE ALL ON TABLE public.flyway_schema_history FROM orbit_app';
    END IF;
END $$;
