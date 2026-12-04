-- Additive provisioning. Existing databases/volumes are preserved.
\set ON_ERROR_STOP on
\getenv practice_password PRACTICE_DB_PASSWORD
SELECT 'CREATE ROLE practice_app LOGIN' WHERE NOT EXISTS(SELECT FROM pg_roles WHERE rolname='practice_app') \gexec
ALTER ROLE practice_app PASSWORD :'practice_password';
SELECT 'CREATE DATABASE practice_db OWNER practice_app' WHERE NOT EXISTS(SELECT FROM pg_database WHERE datname='practice_db') \gexec
REVOKE CONNECT ON DATABASE practice_db FROM PUBLIC;
GRANT CONNECT ON DATABASE practice_db TO practice_app;
