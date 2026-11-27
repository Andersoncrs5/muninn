CREATE SCHEMA shop;

-- Mantém updated_at correto em todo UPDATE (usado pela reconciliação na Fase 7)
CREATE FUNCTION shop.set_updated_at() RETURNS trigger AS $$
BEGIN
    NEW.updated_at := now();
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TABLE shop.customers (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name        text        NOT NULL,
    email       text        NOT NULL UNIQUE,
    created_at  timestamptz NOT NULL DEFAULT now(),
    updated_at  timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE shop.orders (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    customer_id bigint      NOT NULL REFERENCES shop.customers (id),
    status      text        NOT NULL DEFAULT 'CREATED'
                CHECK (status IN ('CREATED', 'CONFIRMED', 'SHIPPED', 'DELIVERED', 'CANCELLED')),
    created_at  timestamptz NOT NULL DEFAULT now(),
    updated_at  timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE shop.order_items (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    order_id    bigint         NOT NULL REFERENCES shop.orders (id) ON DELETE CASCADE,
    product_sku text           NOT NULL,
    quantity    int            NOT NULL CHECK (quantity > 0),
    unit_price  numeric(12, 2) NOT NULL CHECK (unit_price >= 0),
    created_at  timestamptz    NOT NULL DEFAULT now(),
    updated_at  timestamptz    NOT NULL DEFAULT now()
);

-- Um pagamento por pedido: simplifica o "status do pagamento" da projeção
CREATE TABLE shop.payments (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    order_id    bigint         NOT NULL UNIQUE REFERENCES shop.orders (id) ON DELETE CASCADE,
    amount      numeric(12, 2) NOT NULL CHECK (amount >= 0),
    status      text           NOT NULL DEFAULT 'PENDING'
                CHECK (status IN ('PENDING', 'PAID', 'FAILED', 'REFUNDED')),
    created_at  timestamptz    NOT NULL DEFAULT now(),
    updated_at  timestamptz    NOT NULL DEFAULT now()
);

CREATE INDEX idx_orders_customer_id   ON shop.orders (customer_id);
CREATE INDEX idx_order_items_order_id ON shop.order_items (order_id);

CREATE TRIGGER trg_customers_updated_at   BEFORE UPDATE ON shop.customers
    FOR EACH ROW EXECUTE FUNCTION shop.set_updated_at();
CREATE TRIGGER trg_orders_updated_at      BEFORE UPDATE ON shop.orders
    FOR EACH ROW EXECUTE FUNCTION shop.set_updated_at();
CREATE TRIGGER trg_order_items_updated_at BEFORE UPDATE ON shop.order_items
    FOR EACH ROW EXECUTE FUNCTION shop.set_updated_at();
CREATE TRIGGER trg_payments_updated_at    BEFORE UPDATE ON shop.payments
    FOR EACH ROW EXECUTE FUNCTION shop.set_updated_at();