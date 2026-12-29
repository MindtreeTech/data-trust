-- Read-only access for the lakehouse identity (contract section 9) and protected audit log.
-- Role dt_reader gets SELECT on schema dt; db-init/init.sql (local) or the platform scripts (Azure) add members.
IF DATABASE_PRINCIPAL_ID('dt_reader') IS NULL
    EXEC ('CREATE ROLE dt_reader');
GO

GRANT SELECT ON SCHEMA::dt TO dt_reader;
GO

-- If the lake user already exists (local: created by db-init/init.sql), add it now.
IF DATABASE_PRINCIPAL_ID('dt_lake') IS NOT NULL
   AND IS_ROLEMEMBER('dt_reader', 'dt_lake') = 0
    EXEC ('ALTER ROLE dt_reader ADD MEMBER dt_lake');
GO

-- Audit records are append-only.
CREATE TRIGGER audit.trg_audit_log_append_only ON audit.audit_log
INSTEAD OF UPDATE, DELETE
AS
BEGIN
    SET NOCOUNT ON;
    THROW 51001, 'audit.audit_log is append-only.', 1;
END;
GO
