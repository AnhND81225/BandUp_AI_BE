-- Additive provisioning for both fresh and existing volumes. Run as cluster operator.
\set ON_ERROR_STOP on
\getenv content_password CONTENT_DB_PASSWORD
SELECT 'CREATE ROLE content_app LOGIN' WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname='content_app') \gexec
ALTER ROLE content_app PASSWORD :'content_password';
SELECT 'CREATE DATABASE content_db OWNER content_app' WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname='content_db') \gexec
REVOKE CONNECT ON DATABASE content_db FROM PUBLIC;
GRANT CONNECT ON DATABASE content_db TO content_app;
