#!/usr/bin/env bash
set -euo pipefail

psql -v ON_ERROR_STOP=1 \
     --username "$POSTGRES_USER" \
     --dbname "$POSTGRES_DB" \
     -v db="$POSTGRES_DB" \
     -v repl_user="$MUNINN_USER" \
     -v repl_pass="$MUNINN_PASSWORD" \
     -v pub="$MUNINN_PUBLICATION" <<'EOSQL'

CREATE ROLE :"repl_user" WITH LOGIN REPLICATION PASSWORD :'repl_pass';

GRANT CONNECT ON DATABASE :"db" TO :"repl_user";
GRANT USAGE ON SCHEMA shop TO :"repl_user";
GRANT SELECT ON ALL TABLES IN SCHEMA shop TO :"repl_user";
ALTER DEFAULT PRIVILEGES IN SCHEMA shop GRANT SELECT ON TABLES TO :"repl_user";

-- Ler pg_replication_slots, pg_stat_replication e calcular lag
GRANT pg_monitor TO :"repl_user";

-- Publication criada pelo admin, não pelo conector
CREATE PUBLICATION :"pub"
    FOR TABLE shop.customers, shop.orders, shop.order_items, shop.payments;

EOSQL