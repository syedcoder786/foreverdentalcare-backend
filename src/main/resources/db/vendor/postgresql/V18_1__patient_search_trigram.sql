-- PostgreSQL-only: patient search uses LIKE '%term%' on lower(full_name) and phone, which a B-tree cannot serve.
-- Trigram GIN indexes make those searches index-backed. If pg_trgm cannot be installed (no privilege), this is
-- skipped with a notice instead of failing startup; search still works, just without the index.
DO $$
BEGIN
    BEGIN
        CREATE EXTENSION IF NOT EXISTS pg_trgm;
    EXCEPTION WHEN OTHERS THEN
        RAISE NOTICE 'pg_trgm not available (%), skipping trigram indexes', SQLERRM;
    END;

    IF EXISTS (SELECT 1 FROM pg_opclass WHERE opcname = 'gin_trgm_ops') THEN
        CREATE INDEX IF NOT EXISTS idx_patients_full_name_trgm ON patients USING gin (lower(full_name) gin_trgm_ops);
        CREATE INDEX IF NOT EXISTS idx_patients_phone_trgm ON patients USING gin (phone gin_trgm_ops);
    END IF;
END
$$;
