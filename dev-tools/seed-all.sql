-- One-shot seed for a FRESH database (local dev / the containerized db_loyalty). NOT for prod.
-- Creates everything the app and the front need to work from zero:
--   * base test customers
--   * the "Moj Kiosk" business (real PIB 103915893 - matches the sample receipt in dev-tools)
--   * all the mock venues/rewards/activity (via dev-tools/seed-mock-data.sql)
--
-- Run it from the repo root AFTER the app has started once (so Hibernate has created the tables).
-- It pulls in seed-mock-data.sql with \ir, so run it with a psql client that can see the file:
--
--   # containerized DB (docker-compose "db" service, exposed on host port 5433):
--   psql -h localhost -p 5433 -U <user> -d db_loyalty -f dev-tools/seed-all.sql
--
--   # no local psql? copy dev-tools into the container first, then run it there:
--   docker compose cp dev-tools $(docker compose ps -q db | cut -c1-12):/tmp/dev-tools   # or: docker cp
--   docker compose exec db psql -U <user> -d db_loyalty -f /tmp/dev-tools/seed-all.sql
--
-- Safe to run repeatedly: every row has a fixed id and uses ON CONFLICT DO NOTHING.
-- The platform admin is NOT seeded here - the app creates it on startup from PLATFORM_ADMIN_PASSWORD.
--
-- Logins:
--   customers:          seeder@example.com / Password123!   (also ana.petrovic@, marko.jovic@,
--                                                             jelena.nikolic@, secondseed@gmail.com)
--   Moj Kiosk owner:    owner@mojkiosk.test / Mock-Pass-123!
--   mock venue owners:  owner@<slug>.mock   / Mock-Pass-123!   (see seed-mock-data.sql)

BEGIN;

-- ---------------------------------------------------------------- base test customers
-- password for all: Password123!
INSERT INTO customers (id, created_at, updated_at, display_name, email, password_hash, phone, status, username)
VALUES
  (md5('seed:customer:seeder')::uuid,  now(), now(), 'Seed Tester',    'seeder@example.com',
     '$2a$10$KoxtWvr25drY5Rb4ci./ceDjEbCw05HPwU.5A3zWpKAmVx4sfcNLS', NULL, 'ACTIVE', 'seederUsername'),
  (md5('seed:customer:second')::uuid,  now(), now(), 'Second Seed',    'secondseed@gmail.com',
     '$2a$10$KoxtWvr25drY5Rb4ci./ceDjEbCw05HPwU.5A3zWpKAmVx4sfcNLS', NULL, 'ACTIVE', 'user_two'),
  (md5('seed:customer:ana')::uuid,     now(), now(), 'Ana Petrovic',   'ana.petrovic@example.com',
     '$2a$10$KoxtWvr25drY5Rb4ci./ceDjEbCw05HPwU.5A3zWpKAmVx4sfcNLS', NULL, 'ACTIVE', 'ana_petrovic'),
  (md5('seed:customer:marko')::uuid,   now(), now(), 'Marko Jovic',    'marko.jovic@example.com',
     '$2a$10$KoxtWvr25drY5Rb4ci./ceDjEbCw05HPwU.5A3zWpKAmVx4sfcNLS', NULL, 'ACTIVE', 'marko_jovic'),
  (md5('seed:customer:jelena')::uuid,  now(), now(), 'Jelena Nikolic', 'jelena.nikolic@example.com',
     '$2a$10$KoxtWvr25drY5Rb4ci./ceDjEbCw05HPwU.5A3zWpKAmVx4sfcNLS', NULL, 'ACTIVE', 'jelena_nikolic')
ON CONFLICT DO NOTHING;

-- ---------------------------------------------------------------- Moj Kiosk (real PIB)
-- Matches the sample receipt in dev-tools/claim-moj-kiosk.json so a real scan can be claimed.
INSERT INTO tenants (id, created_at, updated_at, name, legal_name, pib, status)
VALUES (md5('seed:tenant:mojkiosk')::uuid, now(), now(), 'Moj Kiosk', 'MOJ KIOSK DOO BEOGRAD', '103915893', 'ACTIVE')
ON CONFLICT DO NOTHING;

INSERT INTO roles (id, created_at, updated_at, name, tenant_id)
VALUES (md5('seed:role:mojkiosk:OWNER')::uuid, now(), now(), 'OWNER', md5('seed:tenant:mojkiosk')::uuid)
ON CONFLICT DO NOTHING;

INSERT INTO staff_users (id, created_at, updated_at, email, password_hash, status, tenant_id)
VALUES (md5('seed:staff:mojkiosk:owner')::uuid, now(), now(), 'owner@mojkiosk.test',
        '$2a$10$GH2yb8wAh9e1WBcwNZL7p.I5RxVdKUm7WCFogNaMm9XFg0BDnCDVG',  -- Mock-Pass-123!
        'ACTIVE', md5('seed:tenant:mojkiosk')::uuid)
ON CONFLICT DO NOTHING;

INSERT INTO staff_user_roles (staff_user_id, role_id)
VALUES (md5('seed:staff:mojkiosk:owner')::uuid, md5('seed:role:mojkiosk:OWNER')::uuid)
ON CONFLICT DO NOTHING;

-- Venue id is pinned to the value used in the docs / Swagger examples.
INSERT INTO venues (id, created_at, updated_at, name, address, city, country, latitude, longitude,
                    geo_source, image_path, pib, status, timezone, type, tenant_id)
VALUES ('3eb7e453-ddd6-4e9b-b3ec-640bc4beedb6', now(), now(),
        'Moj Kiosk - Bulevar despota Stefana 68', 'Bulevar despota Stefana 68 (ispred Maxi)',
        'Beograd', 'RS', NULL, NULL, 'MANUAL', NULL, '103915893', 'ACTIVE', 'Europe/Belgrade',
        'DEFAULT', md5('seed:tenant:mojkiosk')::uuid)
ON CONFLICT DO NOTHING;

INSERT INTO venue_staff_assignments (id, created_at, updated_at, active, assigned_at, staff_user_id, venue_id)
VALUES (md5('seed:vsa:mojkiosk:owner')::uuid, now(), now(), true, now(),
        md5('seed:staff:mojkiosk:owner')::uuid, '3eb7e453-ddd6-4e9b-b3ec-640bc4beedb6')
ON CONFLICT DO NOTHING;

COMMIT;

-- ---------------------------------------------------------------- mock venues + activity
-- Runs seed-mock-data.sql from this file's directory (needs the customers above to exist).
\ir seed-mock-data.sql
