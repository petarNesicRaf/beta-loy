-- Removes everything dev-tools/seed-mock-data.sql inserted (mock tenants have a PIB starting
-- with 9000000), including anything the app created on top of it for those venues (claims,
-- points, redemptions...). Customers themselves are kept.
--
--   psql -h localhost -U <user> -d db_loyalty_staging -f dev-tools/seed-mock-data-cleanup.sql

BEGIN;

CREATE TEMP TABLE mock_t ON COMMIT DROP AS SELECT id FROM tenants WHERE pib LIKE '9000000%';
CREATE TEMP TABLE mock_v ON COMMIT DROP AS SELECT id FROM venues WHERE tenant_id IN (SELECT id FROM mock_t);

DELETE FROM redemption_decisions WHERE redemption_request_id IN
  (SELECT id FROM redemption_requests WHERE venue_id IN (SELECT id FROM mock_v));
DELETE FROM redemption_requests WHERE venue_id IN (SELECT id FROM mock_v);
DELETE FROM points_ledger_entries WHERE venue_id IN (SELECT id FROM mock_v);
DELETE FROM points_accounts WHERE venue_id IN (SELECT id FROM mock_v);
DELETE FROM receipt_claim_allocations WHERE receipt_claim_id IN
  (SELECT id FROM receipt_claims WHERE venue_id IN (SELECT id FROM mock_v));
DELETE FROM receipt_claims WHERE venue_id IN (SELECT id FROM mock_v);
DELETE FROM receipts WHERE venue_id IN (SELECT id FROM mock_v);
DELETE FROM venue_favorites WHERE venue_id IN (SELECT id FROM mock_v);
DELETE FROM venue_daily_stats WHERE venue_id IN (SELECT id FROM mock_v);
DELETE FROM venue_hourly_stats WHERE venue_id IN (SELECT id FROM mock_v);
DELETE FROM rewards WHERE venue_id IN (SELECT id FROM mock_v);
DELETE FROM points_rule WHERE venue_id IN (SELECT id FROM mock_v);
DELETE FROM venue_staff_assignments WHERE venue_id IN (SELECT id FROM mock_v);
DELETE FROM venues WHERE id IN (SELECT id FROM mock_v);
DELETE FROM refresh_tokens WHERE tenant_id IN (SELECT id FROM mock_t);
DELETE FROM staff_user_roles WHERE staff_user_id IN (SELECT id FROM staff_users WHERE tenant_id IN (SELECT id FROM mock_t));
DELETE FROM staff_users WHERE tenant_id IN (SELECT id FROM mock_t);
DELETE FROM roles WHERE tenant_id IN (SELECT id FROM mock_t);
DELETE FROM tenants WHERE id IN (SELECT id FROM mock_t);

COMMIT;
