-- Explicit additive provisioning. Run as cluster operator after backup; never reset volumes.
\set ON_ERROR_STOP on
\getenv assessment_password ASSESSMENT_DB_PASSWORD
\getenv ai_password AI_DB_PASSWORD
SELECT 'CREATE ROLE assessment_app LOGIN' WHERE NOT EXISTS(SELECT FROM pg_roles WHERE rolname='assessment_app') \gexec
ALTER ROLE assessment_app PASSWORD :'assessment_password';
SELECT 'CREATE DATABASE assessment_db OWNER assessment_app' WHERE NOT EXISTS(SELECT FROM pg_database WHERE datname='assessment_db') \gexec
REVOKE CONNECT ON DATABASE assessment_db FROM PUBLIC;
GRANT CONNECT ON DATABASE assessment_db TO assessment_app;
SELECT 'CREATE ROLE ai_app LOGIN' WHERE NOT EXISTS(SELECT FROM pg_roles WHERE rolname='ai_app') \gexec
ALTER ROLE ai_app PASSWORD :'ai_password';
SELECT 'CREATE DATABASE ai_db OWNER ai_app' WHERE NOT EXISTS(SELECT FROM pg_database WHERE datname='ai_db') \gexec
REVOKE CONNECT ON DATABASE ai_db FROM PUBLIC;
GRANT CONNECT ON DATABASE ai_db TO ai_app;
\connect content_db
CREATE EXTENSION IF NOT EXISTS vector;
\connect postgres
