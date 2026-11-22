-- Repair orders reference their source incident by identifier.
ALTER TABLE workorders DROP CONSTRAINT workorders_organization_id_incident_id_fkey;
ALTER TABLE workorders ADD CONSTRAINT workorders_incident_id_fkey FOREIGN KEY(incident_id) REFERENCES incidents(id);
