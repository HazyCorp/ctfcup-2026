-- A blocked JetStream stream must not make healthy streams scan its backlog.
CREATE INDEX outbox_nats_subject_available_idx
  ON outbox ((split_part(subject,'.',1)),available_at,created_at,id)
  WHERE destination='nats' AND delivered_at IS NULL;
