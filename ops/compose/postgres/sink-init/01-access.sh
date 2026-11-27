#!/usr/bin/env bash
set -euo pipefail

psql -v ON_ERROR_STOP=1 \
     --username "$POSTGRES_USER" \
     --dbname "$POSTGRES_DB" \
     -v db="$POSTGRES_DB" \
     -v sink_user="$MUNINN_USER" \
     -v sink_pass="$MUNINN_PASSWORD" <<'EOSQL'

CREATE ROLE :"sink_user" WITH LOGIN PASSWORD :'sink_pass';
GRANT CONNECT ON DATABASE :"db" TO :"sink_user";

-- Vazios por enquanto: o Flyway cria as tabelas na Fase 2
CREATE SCHEMA cdc  AUTHORIZATION :"sink_user";
CREATE SCHEMA read AUTHORIZATION :"sink_user";

EOSQL