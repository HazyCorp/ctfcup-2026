-- A repair order can be re-assigned to the incident it restores after the fact
-- (for example when a dispatcher consolidates several orders under one incident).
-- The old composite key tied the order to its original incident's organization,
-- so drop it before the command projection starts accepting a new incident_id.
ALTER TABLE workorders DROP CONSTRAINT workorders_incident_id_fkey;
