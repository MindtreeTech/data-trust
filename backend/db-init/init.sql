-- DataTrust local database bootstrap (contract section 9). Idempotent; run as sa with sqlcmd:
--   sqlcmd -S sqlserver -U sa -P "$MSSQL_SA_PASSWORD" -C -b -i init.sql \
--     -v DT_DB_PASSWORD="DtLocal#App2026" DT_LAKE_DB_PASSWORD="DtLocal#Lake2026"
-- Creates database DataTrust, login/user dt_app (db_owner; Flyway runs as it and owns schemas dt and audit)
-- and login/user dt_lake (read-only on schema dt via role dt_reader; SELECT is granted by Flyway V2__access.sql).
SET NOCOUNT ON;
GO

IF DB_ID(N'DataTrust') IS NULL
BEGIN
    PRINT 'Creating database DataTrust';
    CREATE DATABASE DataTrust;
END
GO

IF (SELECT is_read_committed_snapshot_on FROM sys.databases WHERE name = N'DataTrust') = 0
    ALTER DATABASE DataTrust SET READ_COMMITTED_SNAPSHOT ON WITH ROLLBACK IMMEDIATE;
GO

-- Logins (server level)
IF SUSER_ID(N'dt_app') IS NULL
    CREATE LOGIN dt_app WITH PASSWORD = N'$(DT_DB_PASSWORD)', CHECK_POLICY = OFF, DEFAULT_DATABASE = DataTrust;
ELSE
    ALTER LOGIN dt_app WITH PASSWORD = N'$(DT_DB_PASSWORD)';
GO

IF SUSER_ID(N'dt_lake') IS NULL
    CREATE LOGIN dt_lake WITH PASSWORD = N'$(DT_LAKE_DB_PASSWORD)', CHECK_POLICY = OFF, DEFAULT_DATABASE = DataTrust;
ELSE
    ALTER LOGIN dt_lake WITH PASSWORD = N'$(DT_LAKE_DB_PASSWORD)';
GO

USE DataTrust;
GO

IF DATABASE_PRINCIPAL_ID(N'dt_app') IS NULL
    CREATE USER dt_app FOR LOGIN dt_app WITH DEFAULT_SCHEMA = dt;
GO
IF IS_ROLEMEMBER(N'db_owner', N'dt_app') = 0
    ALTER ROLE db_owner ADD MEMBER dt_app;
GO

IF DATABASE_PRINCIPAL_ID(N'dt_lake') IS NULL
    CREATE USER dt_lake FOR LOGIN dt_lake WITH DEFAULT_SCHEMA = dt;
GO

-- dt_reader is normally created by Flyway (V2__access.sql); create it here too so the order of
-- db-init and the first backend start does not matter. Flyway grants SELECT ON SCHEMA::dt to it.
IF DATABASE_PRINCIPAL_ID(N'dt_reader') IS NULL
    CREATE ROLE dt_reader;
GO
IF IS_ROLEMEMBER(N'dt_reader', N'dt_lake') = 0
    ALTER ROLE dt_reader ADD MEMBER dt_lake;
GO
-- If schema dt already exists (backend started before), grant now as well.
IF SCHEMA_ID(N'dt') IS NOT NULL
    GRANT SELECT ON SCHEMA::dt TO dt_reader;
GO

PRINT 'DataTrust database bootstrap complete';
GO
