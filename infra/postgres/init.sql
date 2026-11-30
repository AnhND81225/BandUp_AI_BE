\set ON_ERROR_STOP on
\getenv identity_password IDENTITY_DB_PASSWORD
\getenv profile_password PROFILE_DB_PASSWORD
REVOKE CONNECT ON DATABASE postgres FROM PUBLIC;
CREATE ROLE identity_app LOGIN PASSWORD :'identity_password';
CREATE ROLE profile_app LOGIN PASSWORD :'profile_password';
CREATE DATABASE identity_db OWNER identity_app;
CREATE DATABASE profile_db OWNER profile_app;
REVOKE CONNECT ON DATABASE identity_db FROM PUBLIC;
REVOKE CONNECT ON DATABASE profile_db FROM PUBLIC;
GRANT CONNECT ON DATABASE identity_db TO identity_app;
GRANT CONNECT ON DATABASE profile_db TO profile_app;
