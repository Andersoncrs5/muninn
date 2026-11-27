INSERT INTO shop.customers (name, email) VALUES
    ('Maria Silva',  'maria@example.com'),
    ('João Souza',   'joao@example.com'),
    ('Zoë Müller',   'zoe@example.com');

INSERT INTO shop.orders (customer_id, status) VALUES
    (1, 'CONFIRMED'),
    (2, 'CREATED');

INSERT INTO shop.order_items (order_id, product_sku, quantity, unit_price) VALUES
    (1, 'SKU-001', 1, 100.00),
    (1, 'SKU-002', 2,  25.00),
    (2, 'SKU-003', 1,  80.50);

INSERT INTO shop.payments (order_id, amount, status) VALUES
    (1, 150.00, 'PAID'),
    (2,  80.50, 'PENDING');