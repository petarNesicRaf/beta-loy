-- Mock data for front-end work on the local staging DB (db_loyalty_staging). NOT for prod.
--
--   psql -h localhost -U <user> -d db_loyalty_staging -f dev-tools/seed-mock-data.sql
--
-- Safe to run repeatedly: every id is derived from a fixed key (md5(key)::uuid) and inserted with
-- ON CONFLICT DO NOTHING, so a second run changes nothing. Remove it all again with
-- dev-tools/seed-mock-data-cleanup.sql. All mock tenants have a PIB starting with 9000000.
--
-- What you get:
--   6 tenants, 13 venues (12 active + 1 inactive) in Beograd / Novi Sad / Nis / Kragujevac,
--   with coordinates and Cloudinary demo images (samples/...)
--   points rule per venue, 4-6 rewards per venue (BRONZE/SILVER/GOLD, stock, daily limit,
--   time-limited, one inactive), owner + cashier accounts per tenant,
--   points history (receipts -> claims -> ledger) for the existing test customers,
--   approved/fulfilled/rejected redemptions, favorites, 30 days of venue analytics.
--
-- Logins (password for all: Mock-Pass-123!):
--   owner@<slug>.mock   OWNER of all venues of the tenant
--   kasa@<slug>.mock    STAFF of the tenant's first venue
--   slugs: zrno, burgerlab, gradskanoc, klas, sushibowl, mirisna

BEGIN;

SELECT setseed(0.42);

CREATE TEMP TABLE mock_tenant (slug text, name text, legal_name text, pib text) ON COMMIT DROP;
INSERT INTO mock_tenant VALUES
  ('zrno',       'Kafeterija Zrno',     'ZRNO KAFA DOO BEOGRAD',          '900000001'),
  ('burgerlab',  'Burger Lab',          'BURGER LAB DOO BEOGRAD',         '900000002'),
  ('gradskanoc', 'Bar Gradska Noc',     'GRADSKA NOC DOO NOVI SAD',       '900000003'),
  ('klas',       'Pekara Klas',         'KLAS PEKARSTVO DOO KRAGUJEVAC',  '900000004'),
  ('sushibowl',  'Sushi & Bowl',        'SUSHI I BOWL DOO BEOGRAD',       '900000005'),
  ('mirisna',    'Cajdzinica Mirisna',  'MIRISNA DOO NIS',                '900000006');

-- ord = order within tenant (ord 1 gets the cashier)
CREATE TEMP TABLE mock_venue (key text, slug text, ord int, name text, address text, city text,
                              lat float8, lng float8, type text, status text, image text) ON COMMIT DROP;
INSERT INTO mock_venue VALUES
  ('zrno-dorcol',     'zrno', 1, 'Zrno Dorcol',              'Cara Dusana 45',               'Beograd',    44.8228, 20.4619, 'COFFEE',    'ACTIVE',   'samples/coffee'),
  ('zrno-vracar',     'zrno', 2, 'Zrno Vracar',              'Njegoseva 12',                 'Beograd',    44.8019, 20.4747, 'COFFEE',    'ACTIVE',   'samples/cup-on-a-table'),
  ('zrno-ns',         'zrno', 3, 'Zrno Novi Sad',            'Zmaj Jovina 8',                'Novi Sad',   45.2555, 19.8449, 'COFFEE',    'ACTIVE',   'samples/breakfast'),
  ('burgerlab-nbg',   'burgerlab', 1, 'Burger Lab Novi Beograd', 'Bulevar Mihajla Pupina 165', 'Beograd',  44.8152, 20.4206, 'FAST_FOOD', 'ACTIVE',   'samples/food/fish-vegetables'),
  ('burgerlab-zemun', 'burgerlab', 2, 'Burger Lab Zemun',    'Glavna 20',                    'Beograd',    44.8434, 20.4108, 'FAST_FOOD', 'ACTIVE',   'samples/food/pot-mussels'),
  ('burgerlab-nis',   'burgerlab', 3, 'Burger Lab Nis',      'Obrenoviceva 30',              'Nis',        43.3196, 21.8958, 'FAST_FOOD', 'ACTIVE',   'samples/food/spices'),
  ('gradskanoc-sava', 'gradskanoc', 1, 'Gradska Noc Savamala', 'Karadjordjeva 43',           'Beograd',    44.8139, 20.4527, 'DRINKS',    'ACTIVE',   'samples/man-on-a-street'),
  ('gradskanoc-ns',   'gradskanoc', 2, 'Gradska Noc Laze Telečkog', 'Laze Teleckog 5',       'Novi Sad',   45.2566, 19.8437, 'DRINKS',    'ACTIVE',   'samples/landscapes/architecture-signs'),
  ('klas-zvezdara',   'klas', 1, 'Pekara Klas Zvezdara',     'Bulevar kralja Aleksandra 320','Beograd',    44.7957, 20.4985, 'DEFAULT',   'ACTIVE',   'samples/food/dessert'),
  ('klas-kg',         'klas', 2, 'Pekara Klas Kragujevac',   'Kralja Petra I 14',            'Kragujevac', 44.0142, 20.9116, 'DEFAULT',   'ACTIVE',   'samples/dessert-on-a-plate'),
  ('sushibowl-vracar','sushibowl', 1, 'Sushi & Bowl Vracar', 'Makenzijeva 57',               'Beograd',    44.7983, 20.4728, 'FAST_FOOD', 'ACTIVE',   'samples/food/fish-vegetables'),
  ('mirisna-nis',     'mirisna', 1, 'Cajdzinica Mirisna',    'Kopitareva 3',                 'Nis',        43.3209, 21.8954, 'COFFEE',    'ACTIVE',   'samples/cup-on-a-table'),
  ('mirisna-nis2',    'mirisna', 2, 'Mirisna Tvrdjava (zatvoreno)', 'Tvrdjava bb',           'Nis',        43.3243, 21.8952, 'COFFEE',    'INACTIVE', NULL);

-- Rewards per venue type. valid_days: NULL = no end date, otherwise ends N days from now.
CREATE TEMP TABLE mock_reward_tpl (type text, rkey text, name text, description text, cost bigint, tier text,
                                   stock int, per_day int, valid_days int, status text, image text) ON COMMIT DROP;
INSERT INTO mock_reward_tpl VALUES
  ('COFFEE', 'espresso',  'Espresso gratis',        'Jedan espresso po izboru.',                      50,  'BRONZE', NULL, 1,    NULL, 'ACTIVE',   'samples/coffee'),
  ('COFFEE', 'kapucino',  'Kapucino',               'Kapucino ili flat white, bilo koja velicina.',   80,  'BRONZE', NULL, NULL, NULL, 'ACTIVE',   'samples/cup-on-a-table'),
  ('COFFEE', 'kolac',     'Kolac po izboru',        'Bilo koji kolac iz vitrine.',                    150, 'SILVER', NULL, NULL, NULL, 'ACTIVE',   'samples/food/dessert'),
  ('COFFEE', 'kesa',      'Kesa kafe 250g',         'Zrno ili mlevena, ogranicena kolicina.',         300, 'SILVER', 20,   NULL, NULL, 'ACTIVE',   'samples/coffee'),
  ('COFFEE', 'dorucak',   'Dorucak za dvoje',       'Dva dorucka i dve kafe, vikendom do 12h.',       450, 'GOLD',   NULL, NULL, 30,   'ACTIVE',   'samples/breakfast'),
  ('COFFEE', 'sezonski',  'Sezonski latte',         'Bundeva latte - sezona je zavrsena.',            120, 'SILVER', NULL, NULL, NULL, 'INACTIVE', NULL),
  ('FAST_FOOD', 'pomfrit','Pomfrit',                'Srednji pomfrit uz bilo koju porudzbinu.',       60,  'BRONZE', NULL, 2,    NULL, 'ACTIVE',   'samples/food/spices'),
  ('FAST_FOOD', 'shake',  'Milkshake',              'Vanila, cokolada ili jagoda.',                   90,  'BRONZE', NULL, NULL, NULL, 'ACTIVE',   'samples/dessert-on-a-plate'),
  ('FAST_FOOD', 'burger', 'Klasik burger',          'Burger sa prilogom po izboru.',                  200, 'SILVER', NULL, 1,    NULL, 'ACTIVE',   'samples/food/fish-vegetables'),
  ('FAST_FOOD', 'meni2',  'Meni za dvoje',          'Dva burgera, dva priloga i dva pica.',           450, 'GOLD',   15,   NULL, 14,   'ACTIVE',   'samples/food/pot-mussels'),
  ('FAST_FOOD', 'majica', 'Majica sa logom',        'Limitirana kolekcija.',                          700, 'GOLD',   5,    NULL, NULL, 'ACTIVE',   NULL),
  ('DRINKS', 'pivo',      'Toceno pivo 0.5l',       'Domace toceno pivo.',                            70,  'BRONZE', NULL, 2,    NULL, 'ACTIVE',   'samples/man-on-a-street'),
  ('DRINKS', 'koktel',    'Koktel po izboru',       'Bilo koji koktel sa karte.',                     160, 'SILVER', NULL, 1,    NULL, 'ACTIVE',   'samples/landscapes/architecture-signs'),
  ('DRINKS', 'vino',      'Flasa vina',             'Belo ili crveno, kucno vino.',                   500, 'GOLD',   10,   NULL, NULL, 'ACTIVE',   NULL),
  ('DRINKS', 'separe',    'Rezervacija separea',    'Separe za 6 osoba, petak ili subota.',           900, 'GOLD',   NULL, 1,    60,   'ACTIVE',   NULL),
  ('DEFAULT', 'kifla',    'Kifla ili pereca',       'Svez proizvod iz jutarnje ture.',                20,  'BRONZE', NULL, 3,    NULL, 'ACTIVE',   'samples/breakfast'),
  ('DEFAULT', 'burek',    'Burek i jogurt',         'Burek sa sirom ili mesom i jogurt.',             60,  'BRONZE', NULL, 1,    NULL, 'ACTIVE',   'samples/food/spices'),
  ('DEFAULT', 'torta',    'Parce torte',            'Torta dana.',                                    120, 'SILVER', NULL, NULL, NULL, 'ACTIVE',   'samples/food/dessert'),
  ('DEFAULT', 'slavski',  'Slavski kolac',          'Po porudzbini, 3 dana unapred.',                 600, 'GOLD',   8,    NULL, NULL, 'ACTIVE',   'samples/dessert-on-a-plate');

-- Existing test customers (only those present get activity).
CREATE TEMP TABLE mock_customer ON COMMIT DROP AS
  SELECT id, email FROM customers
  WHERE email IN ('seeder@example.com', 'ana.petrovic@example.com', 'marko.jovic@example.com',
                  'jelena.nikolic@example.com', 'secondseed@gmail.com');

-- ---------------------------------------------------------------- tenants, roles, staff
INSERT INTO tenants (id, created_at, updated_at, name, legal_name, pib, status)
SELECT md5('mock:tenant:' || slug)::uuid, now(), now(), name, legal_name, pib, 'ACTIVE' FROM mock_tenant
ON CONFLICT DO NOTHING;

INSERT INTO roles (id, created_at, updated_at, name, tenant_id)
SELECT md5('mock:role:' || slug || ':' || r)::uuid, now(), now(), r, md5('mock:tenant:' || slug)::uuid
FROM mock_tenant, unnest(ARRAY['OWNER', 'STAFF']) r
ON CONFLICT DO NOTHING;

INSERT INTO staff_users (id, created_at, updated_at, email, password_hash, status, tenant_id)
SELECT md5('mock:staff:' || slug || ':' || r)::uuid, now(), now(),
       CASE r WHEN 'OWNER' THEN 'owner@' ELSE 'kasa@' END || slug || '.mock',
       '$2a$10$GH2yb8wAh9e1WBcwNZL7p.I5RxVdKUm7WCFogNaMm9XFg0BDnCDVG',  -- Mock-Pass-123!
       'ACTIVE', md5('mock:tenant:' || slug)::uuid
FROM mock_tenant, unnest(ARRAY['OWNER', 'STAFF']) r
ON CONFLICT DO NOTHING;

INSERT INTO staff_user_roles (staff_user_id, role_id)
SELECT md5('mock:staff:' || slug || ':' || r)::uuid, md5('mock:role:' || slug || ':' || r)::uuid
FROM mock_tenant, unnest(ARRAY['OWNER', 'STAFF']) r
ON CONFLICT DO NOTHING;

-- ---------------------------------------------------------------- venues + assignments + rules
INSERT INTO venues (id, created_at, updated_at, name, address, city, country, latitude, longitude,
                    geo_source, image_path, pib, status, timezone, type, tenant_id)
SELECT md5('mock:venue:' || v.key)::uuid, now() - interval '120 days', now(), v.name, v.address, v.city, 'RS',
       v.lat, v.lng, 'MANUAL', v.image, t.pib, v.status, 'Europe/Belgrade', v.type, md5('mock:tenant:' || v.slug)::uuid
FROM mock_venue v JOIN mock_tenant t USING (slug)
ON CONFLICT DO NOTHING;

-- owner on every venue of the tenant (needed for image upload etc.), cashier on venue #1
INSERT INTO venue_staff_assignments (id, created_at, updated_at, active, assigned_at, staff_user_id, venue_id)
SELECT md5('mock:vsa:' || v.key || ':OWNER')::uuid, now(), now(), true, now(),
       md5('mock:staff:' || v.slug || ':OWNER')::uuid, md5('mock:venue:' || v.key)::uuid
FROM mock_venue v
UNION ALL
SELECT md5('mock:vsa:' || v.key || ':STAFF')::uuid, now(), now(), true, now(),
       md5('mock:staff:' || v.slug || ':STAFF')::uuid, md5('mock:venue:' || v.key)::uuid
FROM mock_venue v WHERE v.ord = 1
ON CONFLICT DO NOTHING;

-- 1 pt / 100 RSD by default; Burger Lab gives 2 pt / 100 RSD, the bar rounds to nearest
INSERT INTO points_rule (id, created_at, updated_at, active_from, active_to, base_factor,
                         claim_window_minutes, max_recipients_per_receipt, rounding_mode, venue_id)
SELECT md5('mock:rule:' || v.key)::uuid, now(), now(), now() - interval '120 days', NULL,
       CASE v.slug WHEN 'burgerlab' THEN 0.02 WHEN 'gradskanoc' THEN 0.015 ELSE 0.01 END,
       1440, 6, CASE v.slug WHEN 'gradskanoc' THEN 'NEAREST' ELSE 'FLOOR' END,
       md5('mock:venue:' || v.key)::uuid
FROM mock_venue v
ON CONFLICT DO NOTHING;

-- ---------------------------------------------------------------- rewards
INSERT INTO rewards (id, created_at, updated_at, name, description, image_path, points_cost, tier,
                     stock, per_customer_limit_per_day, status, valid_from, valid_to, venue_id)
SELECT md5('mock:reward:' || v.key || ':' || r.rkey)::uuid, now() - interval '60 days', now(),
       r.name, r.description, r.image, r.cost, r.tier, r.stock, r.per_day, r.status,
       now() - interval '60 days',
       CASE WHEN r.valid_days IS NULL THEN NULL ELSE now() + make_interval(days => r.valid_days) END,
       md5('mock:venue:' || v.key)::uuid
FROM mock_venue v JOIN mock_reward_tpl r ON r.type = v.type
ON CONFLICT DO NOTHING;

-- ---------------------------------------------------------------- customer activity
-- Each customer visits a different subset of the active venues, 2-9 receipts each over 60 days.
CREATE TEMP TABLE mock_visit ON COMMIT DROP AS
SELECT c.id AS customer_id, c.email, v.key AS venue_key, v.slug, n,
       md5('mock:visit:' || c.email || ':' || v.key || ':' || n)::uuid AS receipt_id,
       md5('mock:claim:' || c.email || ':' || v.key || ':' || n)::uuid AS claim_id,
       round((250 + random() * 3200)::numeric, 2) AS amount,
       now() - make_interval(days => (random() * 60)::int, hours => (random() * 12)::int) AS issued_at
FROM mock_customer c
JOIN mock_venue v ON v.status = 'ACTIVE'
  AND abs(hashtext(c.email || v.key)) % 3 <> 0   -- ~2/3 of venues per customer
  OR (c.email = 'seeder@example.com' AND v.status = 'ACTIVE' AND v.ord = 1)  -- seeder always has these
CROSS JOIN LATERAL generate_series(1, 2 + abs(hashtext(c.email || v.key || 'n')) % 8) n;

INSERT INTO receipts (id, created_at, updated_at, tenant_id, amount, currency, external_receipt_id,
                      issued_at, pib, receipt_hash, status, venue_id)
SELECT mv.receipt_id, mv.issued_at, mv.issued_at, md5('mock:tenant:' || mv.slug)::uuid, mv.amount, 'RSD',
       'MOCK-' || upper(substr(md5(mv.receipt_id::text), 1, 8)) || '-' || mv.n,
       mv.issued_at, t.pib, md5('mock:hash:' || mv.receipt_id), 'VALID', md5('mock:venue:' || mv.venue_key)::uuid
FROM mock_visit mv JOIN mock_tenant t USING (slug)
ON CONFLICT DO NOTHING;

INSERT INTO receipt_claims (id, created_at, updated_at, tenant_id, calculated_points_total, finalized_at,
                            status, initiator_customer_id, receipt_id, venue_id)
SELECT mv.claim_id, mv.issued_at, mv.issued_at, md5('mock:tenant:' || mv.slug)::uuid,
       floor(mv.amount * CASE mv.slug WHEN 'burgerlab' THEN 0.02 WHEN 'gradskanoc' THEN 0.015 ELSE 0.01 END)::bigint,
       mv.issued_at, 'FINALIZED', mv.customer_id, mv.receipt_id, md5('mock:venue:' || mv.venue_key)::uuid
FROM mock_visit mv
ON CONFLICT DO NOTHING;

INSERT INTO points_accounts (id, created_at, updated_at, current_balance, version, customer_id, venue_id)
SELECT DISTINCT ON (mv.customer_id, mv.venue_key)
       md5('mock:account:' || mv.email || ':' || mv.venue_key)::uuid, now(), now(), 0, 0,
       mv.customer_id, md5('mock:venue:' || mv.venue_key)::uuid
FROM mock_visit mv
ON CONFLICT DO NOTHING;

INSERT INTO points_ledger_entries (id, created_at, updated_at, tenant_id, points_delta, source_id, source_type,
                                   type, customer_id, points_account_id, venue_id)
SELECT md5('mock:ledger:' || mv.claim_id)::uuid, rc.finalized_at, rc.finalized_at, rc.tenant_id,
       rc.calculated_points_total, rc.id, 'RECEIPT_CLAIM', 'EARN', mv.customer_id, pa.id, rc.venue_id
FROM mock_visit mv
JOIN receipt_claims rc ON rc.id = mv.claim_id
JOIN points_accounts pa ON pa.customer_id = mv.customer_id AND pa.venue_id = rc.venue_id
ON CONFLICT DO NOTHING;

-- Redemptions: the cheapest active reward at venues where the customer has enough points.
-- Every 3rd one is REJECTED (no points taken), the rest APPROVED and fulfilled (points debited).
CREATE TEMP TABLE mock_redemption ON COMMIT DROP AS
SELECT md5('mock:redemption:' || pa.id)::uuid AS id, pa.id AS account_id, pa.customer_id, pa.venue_id,
       v.tenant_id, rw.id AS reward_id, rw.points_cost,
       now() - make_interval(days => 1 + abs(hashtext(pa.id::text)) % 20) AS requested_at,
       CASE WHEN abs(hashtext(pa.id::text || 'r')) % 3 = 0 THEN 'REJECTED' ELSE 'FULFILLED' END AS status,
       (SELECT id FROM staff_users s WHERE s.tenant_id = v.tenant_id AND s.email LIKE 'owner@%') AS staff_id
FROM points_accounts pa
JOIN venues v ON v.id = pa.venue_id AND v.pib LIKE '9000000%'
CROSS JOIN LATERAL (
  SELECT id, points_cost FROM rewards
  WHERE venue_id = pa.venue_id AND status = 'ACTIVE' ORDER BY points_cost LIMIT 1) rw
WHERE (SELECT coalesce(sum(points_delta), 0) FROM points_ledger_entries l WHERE l.points_account_id = pa.id) >= rw.points_cost * 2;

INSERT INTO redemption_requests (id, created_at, updated_at, tenant_id, approved_at, rejected_at, fulfilled_at,
                                 customer_note, expires_at, idempotency_key, points_cost_snapshot, requested_at,
                                 status, version, customer_id, reward_id, venue_id)
SELECT id, requested_at, requested_at, tenant_id,
       CASE WHEN status = 'FULFILLED' THEN requested_at + interval '1 minute' END,
       CASE WHEN status = 'REJECTED' THEN requested_at + interval '1 minute' END,
       CASE WHEN status = 'FULFILLED' THEN requested_at + interval '3 minutes' END,
       NULL, requested_at + interval '5 minutes', 'mock-' || id, points_cost, requested_at,
       status, 0, customer_id, reward_id, venue_id
FROM mock_redemption
ON CONFLICT DO NOTHING;

INSERT INTO redemption_decisions (id, created_at, updated_at, decided_at, decision, reason, redemption_request_id, staff_user_id)
SELECT md5('mock:decision:' || id)::uuid, requested_at, requested_at, requested_at + interval '1 minute',
       CASE status WHEN 'REJECTED' THEN 'REJECT' ELSE 'APPROVE' END,
       CASE status WHEN 'REJECTED' THEN 'Proizvod trenutno nije dostupan' END,
       id, staff_id
FROM mock_redemption
ON CONFLICT DO NOTHING;

INSERT INTO points_ledger_entries (id, created_at, updated_at, tenant_id, points_delta, source_id, source_type,
                                   type, customer_id, points_account_id, venue_id)
SELECT md5('mock:ledger:' || id)::uuid, requested_at + interval '1 minute', requested_at + interval '1 minute',
       tenant_id, -points_cost, id, 'REDEMPTION_REQUEST', 'DEBIT', customer_id, account_id, venue_id
FROM mock_redemption WHERE status = 'FULFILLED'
ON CONFLICT DO NOTHING;

-- balance = sum of the ledger, exactly as the app would have left it
UPDATE points_accounts pa
SET current_balance = s.total, updated_at = now()
FROM (SELECT points_account_id, sum(points_delta) AS total FROM points_ledger_entries GROUP BY 1) s
WHERE s.points_account_id = pa.id AND pa.id IN (
  SELECT md5('mock:account:' || mv.email || ':' || mv.venue_key)::uuid FROM mock_visit mv);

-- favorites: each customer's two most visited mock venues
INSERT INTO venue_favorites (id, created_at, updated_at, customer_id, venue_id)
SELECT md5('mock:fav:' || customer_id || ':' || venue_id)::uuid, now(), now(), customer_id, venue_id
FROM (SELECT customer_id, md5('mock:venue:' || venue_key)::uuid AS venue_id,
             row_number() OVER (PARTITION BY customer_id ORDER BY count(*) DESC, venue_key) AS rn
      FROM mock_visit GROUP BY customer_id, venue_key) x
WHERE rn <= 2
ON CONFLICT DO NOTHING;

-- ---------------------------------------------------------------- analytics (last 30 days)
INSERT INTO venue_daily_stats (stat_date, venue_id, new_customers, points_issued, points_redeemed,
                               redemptions_fulfilled, revenue, unique_customers, updated_at, visit_count)
SELECT d::date, md5('mock:venue:' || v.key)::uuid,
       (random() * 6)::int,
       (visits * 12 + random() * 200)::int,
       (random() * visits * 4)::int,
       (random() * 5)::int,
       round((visits * (900 + random() * 600))::numeric, 2),
       greatest(1, (visits * 0.8)::int),
       now(),
       visits
FROM mock_venue v
CROSS JOIN generate_series(current_date - 29, current_date, interval '1 day') d
CROSS JOIN LATERAL (SELECT (CASE WHEN extract(isodow FROM d) >= 5 THEN 30 ELSE 18 END
                            + random() * 15)::int AS visits) x
WHERE v.status = 'ACTIVE'
ON CONFLICT DO NOTHING;

-- hourly curve by venue type: coffee peaks in the morning, bars at night, food at lunch/dinner
INSERT INTO venue_hourly_stats (hour_of_day, stat_date, venue_id, visit_count)
SELECT h, d::date, md5('mock:venue:' || v.key)::uuid,
       greatest(0, (CASE v.type
         WHEN 'COFFEE'    THEN 8 * exp(-power(h - 9, 2) / 8.0)  + 4 * exp(-power(h - 16, 2) / 6.0)
         WHEN 'DRINKS'    THEN 10 * exp(-power(h - 22, 2) / 6.0)
         WHEN 'FAST_FOOD' THEN 7 * exp(-power(h - 13, 2) / 4.0)  + 6 * exp(-power(h - 19, 2) / 4.0)
         ELSE                  7 * exp(-power(h - 8, 2) / 6.0)
       END + random() * 2 - 1)::int)
FROM mock_venue v
CROSS JOIN generate_series(current_date - 29, current_date, interval '1 day') d
CROSS JOIN generate_series(7, 23) h
WHERE v.status = 'ACTIVE'
ON CONFLICT DO NOTHING;

COMMIT;

-- quick summary
SELECT t.name AS tenant, count(DISTINCT v.id) AS venues, count(DISTINCT r.id) AS rewards
FROM tenants t JOIN venues v ON v.tenant_id = t.id LEFT JOIN rewards r ON r.venue_id = v.id
WHERE t.pib LIKE '9000000%' GROUP BY t.name ORDER BY t.name;

SELECT c.email, v.name AS venue, pa.current_balance
FROM points_accounts pa JOIN customers c ON c.id = pa.customer_id JOIN venues v ON v.id = pa.venue_id
WHERE v.pib LIKE '9000000%' AND c.email = 'seeder@example.com' ORDER BY v.name;
